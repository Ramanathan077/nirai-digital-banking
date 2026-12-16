package com.banking.ledgerservice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReconciliationServiceTest {

    @Mock
    private LedgerService ledgerService;

    @Mock
    private RestTemplate restTemplate;

    private ReconciliationService reconciliationService;

    @BeforeEach
    void setUp() {
        reconciliationService = new ReconciliationService(
                ledgerService,
                restTemplate,
                "http://tx:8082",
                "http://pay:8083");
    }

    @Test
    @SuppressWarnings("unchecked")
    void reconcileBatchesExistingKeyLookupsInsteadOfNPlusOneQueries() {
        List<Map<String, Object>> payments = List.of(
                Map.of("id", "pay-1", "accountNumber", "111", "amount", "500.00", "status", "COMPLETED", "razorpayPaymentId", "rzp_1"),
                Map.of("id", "pay-2", "accountNumber", "111", "amount", "200.00", "status", "COMPLETED", "razorpayPaymentId", "rzp_2")
        );
        List<Map<String, Object>> txs = List.of(
                Map.of("id", "tx-1", "senderAccountNumber", "111", "receiverAccountNumber", "222", "amount", "100.00", "status", "COMPLETED", "description", "Rent", "referenceNumber", "REF1")
        );

        when(restTemplate.exchange(contains("/payments/internal/summary"), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(payments));
        when(restTemplate.exchange(contains("/transactions/internal/summary"), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(txs));
        when(ledgerService.findExistingJournalKeys(anyCollection()))
                .thenReturn(Set.of("payment:pay-1:settle", "transfer:tx-1:hold", "transfer:tx-1:settle"));
        when(ledgerService.getTrialBalance()).thenReturn(Map.of("balanced", true, "drift", BigDecimal.ZERO));

        Map<String, Object> report = reconciliationService.reconcile(true, List.of("111"), false);

        verify(ledgerService, times(1)).findExistingJournalKeys(anyCollection());
        verify(ledgerService, times(1)).recordPaymentSettled("pay-2", "111", new BigDecimal("200.00"), "rzp_2");
        assertEquals(2, report.get("matchedCount"));
        assertEquals(1, report.get("repairedCount"));
        assertEquals(0, report.get("missingCount"));
    }
}
