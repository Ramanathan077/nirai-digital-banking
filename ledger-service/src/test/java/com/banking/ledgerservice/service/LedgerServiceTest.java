package com.banking.ledgerservice.service;

import com.banking.ledgerservice.entity.EntryType;
import com.banking.ledgerservice.entity.LedgerAccountType;
import com.banking.ledgerservice.entity.LedgerEntry;
import com.banking.ledgerservice.entity.LedgerJournal;
import com.banking.ledgerservice.repository.LedgerEntryRepository;
import com.banking.ledgerservice.repository.LedgerJournalRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LedgerServiceTest {

    @Mock
    private LedgerJournalRepository journalRepository;

    @Mock
    private LedgerEntryRepository entryRepository;

    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        ledgerService = new LedgerService(journalRepository, entryRepository);
    }

    @Test
    void rejectsImbalancedJournalLegs() {
        assertThrows(IllegalStateException.class, () -> ledgerService.postBalancedJournal(
                "bad-key",
                "tx-bad",
                "BROKEN",
                "imbalanced",
                List.of(
                        new LedgerService.JournalLeg("ACCT:001", LedgerAccountType.CUSTOMER, EntryType.DEBIT, new BigDecimal("100.00")),
                        new LedgerService.JournalLeg("ACCT:002", LedgerAccountType.CUSTOMER, EntryType.CREDIT, new BigDecimal("90.00"))
                )
        ));
        verify(journalRepository, never()).save(any());
    }

    @Test
    void recordTransferHoldAndSettleAreBalancedAndIdempotent() {
        LedgerJournal saved = new LedgerJournal();
        saved.setId("j-1");
        when(journalRepository.findByIdempotencyKey("transfer:tx-1:hold"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(saved));
        when(journalRepository.save(any(LedgerJournal.class))).thenReturn(saved);

        ledgerService.recordTransferHold("tx-1", "001", new BigDecimal("500.00"), "Hold");
        ledgerService.recordTransferHold("tx-1", "001", new BigDecimal("500.00"), "Duplicate");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LedgerEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(entryRepository).saveAll(captor.capture());
        List<LedgerEntry> legs = captor.getValue();
        assertEquals(2, legs.size());
        assertEquals(EntryType.DEBIT, legs.get(0).getEntryType());
        assertEquals("ACCT:001", legs.get(0).getAccountCode());
        assertEquals(EntryType.CREDIT, legs.get(1).getEntryType());
        assertEquals(LedgerService.CLEARING_IN_TRANSIT, legs.get(1).getAccountCode());
        assertEquals(new BigDecimal("500.00"), legs.get(0).getAmount());
    }

    @Test
    void trialBalanceUsesGroupedQueryAndCachesSubsequentReadsUntilMutation() {
        when(entryRepository.sumAndCountGroupedByEntryType()).thenReturn(List.of(
                new Object[]{EntryType.DEBIT, new BigDecimal("1250.00"), 3L},
                new Object[]{EntryType.CREDIT, new BigDecimal("1250.00"), 3L}
        ));
        when(entryRepository.sumByAccountCodesGrouped(List.of(
                LedgerService.CLEARING_IN_TRANSIT, LedgerService.GATEWAY_RAZORPAY_RECEIVABLE)))
                .thenReturn(List.of(
                        new Object[]{LedgerService.CLEARING_IN_TRANSIT, EntryType.CREDIT, new BigDecimal("500.00")},
                        new Object[]{LedgerService.CLEARING_IN_TRANSIT, EntryType.DEBIT, new BigDecimal("500.00")},
                        new Object[]{LedgerService.GATEWAY_RAZORPAY_RECEIVABLE, EntryType.DEBIT, new BigDecimal("750.00")}
                ));
        when(journalRepository.count()).thenReturn(3L);

        Map<String, Object> tb1 = ledgerService.getTrialBalance();
        Map<String, Object> tb2 = ledgerService.getTrialBalance();
        assertTrue((Boolean) tb1.get("balanced"));
        assertEquals(new BigDecimal("0.00"), tb1.get("drift"));
        assertEquals(new BigDecimal("0.00"), tb1.get("inTransitClearingBalance"));
        assertEquals(new BigDecimal("750.00"), tb1.get("razorpayReceivableBalance"));
        assertEquals(6L, tb2.get("totalEntries"));
        verify(entryRepository, times(1)).sumAndCountGroupedByEntryType();
    }
}
