package com.banking.ledgerservice.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class ReconciliationService {

    private final LedgerService ledgerService;
    private final RestTemplate restTemplate;
    private final String transactionServiceUrl;
    private final String paymentServiceUrl;
    private final ExecutorService ioPool;

    @Autowired
    public ReconciliationService(
            LedgerService ledgerService,
            @Value("${transaction.service.url:http://localhost:8082}") String transactionServiceUrl,
            @Value("${payment.service.url:http://localhost:8083}") String paymentServiceUrl) {
        this(ledgerService, createRestTemplate(), transactionServiceUrl, paymentServiceUrl);
    }

    ReconciliationService(
            LedgerService ledgerService,
            RestTemplate restTemplate,
            String transactionServiceUrl,
            String paymentServiceUrl) {
        this.ledgerService = ledgerService;
        this.restTemplate = restTemplate;
        this.transactionServiceUrl = transactionServiceUrl;
        this.paymentServiceUrl = paymentServiceUrl;
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2, 4, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(16),
                r -> {
                    Thread t = new Thread(r, "ledger-recon-io");
                    t.setDaemon(true);
                    return t;
                });
        pool.allowCoreThreadTimeOut(true);
        this.ioPool = pool;
    }

    private static RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);
        return new RestTemplate(factory);
    }

    @PreDestroy
    public void shutdown() {
        ioPool.shutdownNow();
    }

    public Map<String, Object> reconcile(boolean repairMissing, Collection<String> scopedAccounts, boolean isAdmin) {
        Set<String> allowedAccounts = scopedAccounts == null ? Set.of() : Set.copyOf(scopedAccounts);

        CompletableFuture<List<Map<String, Object>>> paymentsFuture =
                CompletableFuture.supplyAsync(() -> fetchList(paymentServiceUrl + "/api/v1/payments/internal/summary"), ioPool);
        CompletableFuture<List<Map<String, Object>>> transactionsFuture =
                CompletableFuture.supplyAsync(() -> fetchList(transactionServiceUrl + "/api/v1/transactions/internal/summary"), ioPool);

        List<Map<String, Object>> payments = paymentsFuture.join();
        List<Map<String, Object>> transactions = transactionsFuture.join();

        List<Map<String, Object>> scopedPayments = new ArrayList<>();
        Set<String> candidateKeys = new HashSet<>(payments.size() + transactions.size() * 3);

        for (Map<String, Object> payment : payments) {
            String account = str(payment.get("accountNumber"));
            if ((isAdmin || allowedAccounts.contains(account)) && "COMPLETED".equals(str(payment.get("status")))) {
                scopedPayments.add(payment);
                candidateKeys.add("payment:" + str(payment.get("id")) + ":settle");
            }
        }

        List<Map<String, Object>> scopedTransactions = new ArrayList<>();
        for (Map<String, Object> tx : transactions) {
            String sender = str(tx.get("senderAccountNumber"));
            String receiver = str(tx.get("receiverAccountNumber"));
            if (isAdmin || allowedAccounts.contains(sender) || allowedAccounts.contains(receiver)) {
                scopedTransactions.add(tx);
                String txId = str(tx.get("id"));
                candidateKeys.add("transfer:" + txId + ":hold");
                candidateKeys.add("transfer:" + txId + ":settle");
                candidateKeys.add("transfer:" + txId + ":refund");
            }
        }

        Set<String> existingKeys = ledgerService.findExistingJournalKeys(candidateKeys);

        List<Map<String, Object>> items = new ArrayList<>(scopedPayments.size() + scopedTransactions.size());
        int matched = 0;
        int missing = 0;
        int repaired = 0;

        for (Map<String, Object> payment : scopedPayments) {
            String account = str(payment.get("accountNumber"));
            String status = str(payment.get("status"));
            String paymentId = str(payment.get("id"));
            BigDecimal amount = decimal(payment.get("amount"));
            String razorpayPaymentId = str(payment.get("razorpayPaymentId"));

            boolean hasJournal = existingKeys.contains("payment:" + paymentId + ":settle");
            String reconStatus = hasJournal ? "MATCHED" : "MISSING_LEDGER_ENTRY";
            if (!hasJournal && repairMissing && amount.compareTo(BigDecimal.ZERO) > 0) {
                ledgerService.recordPaymentSettled(paymentId, account, amount, razorpayPaymentId);
                reconStatus = "REPAIRED";
                repaired++;
            } else if (hasJournal) {
                matched++;
            } else {
                missing++;
            }

            Map<String, Object> row = new LinkedHashMap<>(8);
            row.put("source", "RAZORPAY_PAYMENT");
            row.put("referenceId", paymentId);
            row.put("accountNumber", account);
            row.put("amount", amount);
            row.put("sourceStatus", status);
            row.put("reconciliationStatus", reconStatus);
            row.put("externalRef", razorpayPaymentId);
            items.add(row);
        }

        for (Map<String, Object> tx : scopedTransactions) {
            String sender = str(tx.get("senderAccountNumber"));
            String receiver = str(tx.get("receiverAccountNumber"));
            String status = str(tx.get("status"));
            String txId = str(tx.get("id"));
            BigDecimal amount = decimal(tx.get("amount"));
            String description = str(tx.get("description"));

            boolean hasHold = existingKeys.contains("transfer:" + txId + ":hold");
            boolean hasSettle = existingKeys.contains("transfer:" + txId + ":settle");
            boolean hasRefund = existingKeys.contains("transfer:" + txId + ":refund");

            String reconStatus;
            if ("COMPLETED".equals(status)) {
                if (hasHold && hasSettle) {
                    reconStatus = "MATCHED";
                    matched++;
                } else if (repairMissing && amount.compareTo(BigDecimal.ZERO) > 0) {
                    if (!hasHold) ledgerService.recordTransferHold(txId, sender, amount, description);
                    if (!hasSettle) ledgerService.recordTransferSettled(txId, receiver, amount, description);
                    reconStatus = "REPAIRED";
                    repaired++;
                } else {
                    reconStatus = "MISSING_LEDGER_ENTRY";
                    missing++;
                }
            } else if ("FLAGGED".equals(status) || "FAILED".equals(status)) {
                if (hasHold && hasRefund) {
                    reconStatus = "MATCHED";
                    matched++;
                } else if (repairMissing && amount.compareTo(BigDecimal.ZERO) > 0) {
                    if (!hasHold) ledgerService.recordTransferHold(txId, sender, amount, description);
                    if (!hasRefund) ledgerService.recordTransferReversal(txId, sender, amount, str(tx.get("failureReason")));
                    reconStatus = "REPAIRED";
                    repaired++;
                } else {
                    reconStatus = "MISSING_REVERSAL_ENTRY";
                    missing++;
                }
            } else {
                reconStatus = hasHold ? "IN_CLEARING" : "PENDING_HOLD";
                if (hasHold) matched++;
            }

            Map<String, Object> row = new LinkedHashMap<>(8);
            row.put("source", "INTERNAL_TRANSFER");
            row.put("referenceId", txId);
            row.put("accountNumber", sender + " -> " + receiver);
            row.put("amount", amount);
            row.put("sourceStatus", status);
            row.put("reconciliationStatus", reconStatus);
            row.put("externalRef", str(tx.get("referenceNumber")));
            items.add(row);
        }

        Map<String, Object> report = new LinkedHashMap<>(8);
        report.put("trialBalance", ledgerService.getTrialBalance());
        report.put("matchedCount", matched);
        report.put("missingCount", missing);
        report.put("repairedCount", repaired);
        report.put("totalChecked", items.size());
        report.put("items", items);
        report.put("checkedAt", Instant.now().toString());
        return report;
    }

    public Map<String, Object> getAggregatedOutboxStatus() {
        CompletableFuture<Map<String, Object>> txFuture =
                CompletableFuture.supplyAsync(() -> fetchMap(transactionServiceUrl + "/api/v1/transactions/internal/outbox"), ioPool);
        CompletableFuture<Map<String, Object>> payFuture =
                CompletableFuture.supplyAsync(() -> fetchMap(paymentServiceUrl + "/api/v1/payments/internal/outbox"), ioPool);

        Map<String, Object> result = new LinkedHashMap<>(4);
        result.put("transactionOutbox", txFuture.join());
        result.put("paymentOutbox", payFuture.join());
        result.put("checkedAt", Instant.now().toString());
        return result;
    }

    private List<Map<String, Object>> fetchList(String url) {
        try {
            ResponseEntity<List<Map<String, Object>>> resp = restTemplate.exchange(
                    url, HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
            return resp.getBody() != null ? resp.getBody() : List.of();
        } catch (RestClientException ex) {
            log.warn("Reconciliation fetch failed for {}: {}", url, ex.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> fetchMap(String url) {
        try {
            ResponseEntity<Map<String, Object>> resp = restTemplate.exchange(
                    url, HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
            return resp.getBody() != null ? resp.getBody() : Map.of();
        } catch (RestClientException ex) {
            log.warn("Outbox fetch failed for {}: {}", url, ex.getMessage());
            return Map.of("error", ex.getMessage());
        }
    }

    private String str(Object obj) {
        return obj == null ? "" : obj.toString();
    }

    private BigDecimal decimal(Object obj) {
        if (obj == null) return BigDecimal.ZERO;
        try {
            return new BigDecimal(obj.toString());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }
}
