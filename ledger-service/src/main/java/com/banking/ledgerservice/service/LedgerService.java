package com.banking.ledgerservice.service;

import com.banking.ledgerservice.entity.EntryType;
import com.banking.ledgerservice.entity.LedgerAccountType;
import com.banking.ledgerservice.entity.LedgerEntry;
import com.banking.ledgerservice.entity.LedgerJournal;
import com.banking.ledgerservice.repository.LedgerEntryRepository;
import com.banking.ledgerservice.repository.LedgerJournalRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

@Service
@Slf4j
@RequiredArgsConstructor
public class LedgerService {

    public static final String CLEARING_IN_TRANSIT = "CLEARING:IN_TRANSIT";
    public static final String GATEWAY_RAZORPAY_RECEIVABLE = "GATEWAY:RAZORPAY_RECEIVABLE";
    private static final List<String> SPECIAL_ACCOUNTS = List.of(CLEARING_IN_TRANSIT, GATEWAY_RAZORPAY_RECEIVABLE);
    private static final int MAX_ENTRIES_PAGE = 120;
    private static final int MAX_SCOPED_JOURNALS = 60;

    private final LedgerJournalRepository journalRepository;
    private final LedgerEntryRepository entryRepository;
    private final AtomicLong mutationEpoch = new AtomicLong(0);
    private volatile Map<String, Object> cachedTrialBalanceCore;

    public record JournalLeg(String accountCode, LedgerAccountType accountType, EntryType entryType, BigDecimal amount) {}

    public static String customerAccountCode(String accountNumber) {
        return "ACCT:" + accountNumber.trim();
    }

    @Transactional
    public LedgerJournal recordTransferHold(String transactionId, String senderAccountNumber, BigDecimal amount, String description) {
        BigDecimal amt = normalize(amount);
        String desc = description != null && !description.isBlank() ? description : "Transfer hold to clearing";
        return postBalancedJournal(
                "transfer:" + transactionId + ":hold",
                transactionId,
                "TRANSFER_HOLD",
                desc,
                List.of(
                        new JournalLeg(customerAccountCode(senderAccountNumber), LedgerAccountType.CUSTOMER, EntryType.DEBIT, amt),
                        new JournalLeg(CLEARING_IN_TRANSIT, LedgerAccountType.CLEARING, EntryType.CREDIT, amt)
                )
        );
    }

    @Transactional
    public LedgerJournal recordTransferSettled(String transactionId, String receiverAccountNumber, BigDecimal amount, String description) {
        BigDecimal amt = normalize(amount);
        String desc = description != null && !description.isBlank() ? description : "Transfer settlement from clearing";
        return postBalancedJournal(
                "transfer:" + transactionId + ":settle",
                transactionId,
                "TRANSFER_SETTLED",
                desc,
                List.of(
                        new JournalLeg(CLEARING_IN_TRANSIT, LedgerAccountType.CLEARING, EntryType.DEBIT, amt),
                        new JournalLeg(customerAccountCode(receiverAccountNumber), LedgerAccountType.CUSTOMER, EntryType.CREDIT, amt)
                )
        );
    }

    @Transactional
    public LedgerJournal recordTransferReversal(String transactionId, String senderAccountNumber, BigDecimal amount, String reason) {
        BigDecimal amt = normalize(amount);
        String desc = reason != null && !reason.isBlank() ? reason : "Saga compensation contra-entry";
        return postBalancedJournal(
                "transfer:" + transactionId + ":refund",
                transactionId,
                "TRANSFER_REVERSAL",
                desc,
                List.of(
                        new JournalLeg(CLEARING_IN_TRANSIT, LedgerAccountType.CLEARING, EntryType.DEBIT, amt),
                        new JournalLeg(customerAccountCode(senderAccountNumber), LedgerAccountType.CUSTOMER, EntryType.CREDIT, amt)
                )
        );
    }

    @Transactional
    public LedgerJournal recordPaymentSettled(String paymentId, String accountNumber, BigDecimal amount, String razorpayPaymentId) {
        BigDecimal amt = normalize(amount);
        String desc = razorpayPaymentId != null && !razorpayPaymentId.isBlank()
                ? "Razorpay capture " + razorpayPaymentId
                : "Gateway payment settlement";
        return postBalancedJournal(
                "payment:" + paymentId + ":settle",
                paymentId,
                "PAYMENT_SETTLED",
                desc,
                List.of(
                        new JournalLeg(GATEWAY_RAZORPAY_RECEIVABLE, LedgerAccountType.GATEWAY_RECEIVABLE, EntryType.DEBIT, amt),
                        new JournalLeg(customerAccountCode(accountNumber), LedgerAccountType.CUSTOMER, EntryType.CREDIT, amt)
                )
        );
    }

    @Transactional
    public LedgerJournal postBalancedJournal(
            String idempotencyKey,
            String referenceId,
            String eventType,
            String description,
            List<JournalLeg> legs) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey is required");
        }
        if (legs == null || legs.size() < 2) {
            throw new IllegalArgumentException("At least two balanced ledger legs are required");
        }

        LedgerJournal existing = journalRepository.findByIdempotencyKey(idempotencyKey).orElse(null);
        if (existing != null) {
            log.debug("Idempotent ledger skip for key={}", idempotencyKey);
            return existing;
        }

        BigDecimal debitSum = BigDecimal.ZERO;
        BigDecimal creditSum = BigDecimal.ZERO;
        for (JournalLeg leg : legs) {
            BigDecimal amt = normalize(leg.amount());
            if (leg.entryType() == EntryType.DEBIT) {
                debitSum = debitSum.add(amt);
            } else {
                creditSum = creditSum.add(amt);
            }
        }

        if (debitSum.compareTo(creditSum) != 0) {
            throw new IllegalStateException(
                    "Double-entry invariant violated: debits=" + debitSum + " credits=" + creditSum);
        }

        LedgerJournal journal = new LedgerJournal();
        journal.setIdempotencyKey(idempotencyKey);
        journal.setReferenceId(referenceId);
        journal.setEventType(eventType);
        journal.setDescription(truncate(description, 250));
        journal.setTotalAmount(debitSum);

        LedgerJournal saved;
        invalidateTrialBalanceCache();
        try {
            saved = journalRepository.save(journal);
        } catch (DataIntegrityViolationException ex) {
            return journalRepository.findByIdempotencyKey(idempotencyKey)
                    .orElseThrow(() -> ex);
        }

        List<LedgerEntry> entries = new ArrayList<>(legs.size());
        for (JournalLeg leg : legs) {
            LedgerEntry entry = new LedgerEntry();
            entry.setJournalId(saved.getId());
            entry.setAccountCode(leg.accountCode());
            entry.setAccountType(leg.accountType());
            entry.setEntryType(leg.entryType());
            entry.setAmount(normalize(leg.amount()));
            entries.add(entry);
        }
        entryRepository.saveAll(entries);
        invalidateTrialBalanceCache();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    invalidateTrialBalanceCache();
                }
            });
        }
        log.info("Posted balanced journal id={} key={} type={} amount={}",
                saved.getId(), idempotencyKey, eventType, debitSum);
        return saved;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getTrialBalance() {
        Map<String, Object> cached = cachedTrialBalanceCore;
        if (cached != null) {
            Map<String, Object> hit = new LinkedHashMap<>(cached);
            hit.put("verifiedAt", Instant.now().toString());
            return hit;
        }

        long epochAtStart = mutationEpoch.get();
        BigDecimal totalDebits = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal totalCredits = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        long totalEntries = 0L;

        for (Object[] row : entryRepository.sumAndCountGroupedByEntryType()) {
            EntryType type = (EntryType) row[0];
            BigDecimal sum = nonNull((BigDecimal) row[1]);
            long cnt = ((Number) row[2]).longValue();
            totalEntries += cnt;
            if (type == EntryType.DEBIT) {
                totalDebits = sum;
            } else if (type == EntryType.CREDIT) {
                totalCredits = sum;
            }
        }

        BigDecimal clearingCredit = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal clearingDebit = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal gatewayDebit = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal gatewayCredit = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);

        for (Object[] row : entryRepository.sumByAccountCodesGrouped(SPECIAL_ACCOUNTS)) {
            String acct = String.valueOf(row[0]);
            EntryType type = (EntryType) row[1];
            BigDecimal sum = nonNull((BigDecimal) row[2]);
            if (CLEARING_IN_TRANSIT.equals(acct)) {
                if (type == EntryType.CREDIT) clearingCredit = sum;
                else clearingDebit = sum;
            } else if (GATEWAY_RAZORPAY_RECEIVABLE.equals(acct)) {
                if (type == EntryType.DEBIT) gatewayDebit = sum;
                else gatewayCredit = sum;
            }
        }

        BigDecimal drift = totalDebits.subtract(totalCredits).abs();
        BigDecimal inTransitBalance = clearingCredit.subtract(clearingDebit);
        BigDecimal razorpayReceivable = gatewayDebit.subtract(gatewayCredit);

        Map<String, Object> core = new LinkedHashMap<>(10);
        core.put("totalDebits", totalDebits);
        core.put("totalCredits", totalCredits);
        core.put("drift", drift);
        core.put("balanced", drift.compareTo(BigDecimal.ZERO) == 0);
        core.put("inTransitClearingBalance", inTransitBalance);
        core.put("razorpayReceivableBalance", razorpayReceivable);
        core.put("totalJournals", journalRepository.count());
        core.put("totalEntries", totalEntries);

        if (mutationEpoch.get() == epochAtStart) {
            cachedTrialBalanceCore = Map.copyOf(core);
        }

        Map<String, Object> summary = new LinkedHashMap<>(core);
        summary.put("verifiedAt", Instant.now().toString());
        return summary;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getLedgerEntries(Collection<String> scopedAccountNumbers, boolean isAdmin) {
        List<LedgerEntryRepository.LedgerEntryView> rows;
        if (isAdmin) {
            rows = entryRepository.findRecentJoinedEntries(PageRequest.of(0, MAX_ENTRIES_PAGE));
        } else if (scopedAccountNumbers == null || scopedAccountNumbers.isEmpty()) {
            return List.of();
        } else {
            List<String> codes = scopedAccountNumbers.stream()
                    .map(LedgerService::customerAccountCode)
                    .toList();
            List<String> journalIds = entryRepository.findRecentJournalIdsForAccounts(
                    codes, PageRequest.of(0, MAX_SCOPED_JOURNALS));
            if (journalIds.isEmpty()) {
                return List.of();
            }
            rows = entryRepository.findJoinedEntriesByJournalIds(journalIds);
        }

        if (rows.isEmpty()) {
            return List.of();
        }

        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (LedgerEntryRepository.LedgerEntryView view : rows) {
            Map<String, Object> row = new LinkedHashMap<>(12);
            row.put("id", view.getId());
            row.put("journalId", view.getJournalId());
            row.put("referenceId", view.getReferenceId() != null ? view.getReferenceId() : "");
            row.put("eventType", view.getEventType() != null ? view.getEventType() : "");
            row.put("description", view.getDescription() != null ? view.getDescription() : "");
            row.put("accountCode", view.getAccountCode());
            row.put("accountType", view.getAccountType().name());
            row.put("entryType", view.getEntryType().name());
            row.put("amount", view.getAmount());
            row.put("createdAt", view.getCreatedAt());
            result.add(row);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Set<String> findExistingJournalKeys(Collection<String> idempotencyKeys) {
        if (idempotencyKeys == null || idempotencyKeys.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(journalRepository.findExistingIdempotencyKeys(idempotencyKeys));
    }

    private void invalidateTrialBalanceCache() {
        mutationEpoch.incrementAndGet();
        cachedTrialBalanceCore = null;
    }

    private BigDecimal normalize(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Ledger entry amount must be positive");
        }
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal nonNull(BigDecimal value) {
        return value != null ? value.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return null;
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }
}
