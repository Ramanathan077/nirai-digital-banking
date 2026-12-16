package com.banking.frauddetectionservice.service;

import com.banking.frauddetectionservice.client.AccountServiceClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@SuppressWarnings("unchecked")
class FraudDetectionServiceTest {

    @Captor
    private ArgumentCaptor<Map<String, Object>> payloadCaptor;

    @Mock
    private AccountServiceClient accountServiceClient;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @InjectMocks
    private FraudDetectionService fraudDetectionService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(fraudDetectionService, "maxTransactionsPerMinute", 5);
        ReflectionTestUtils.setField(fraudDetectionService, "suspiciousAmountMultiplier", 5.0);
        ReflectionTestUtils.setField(fraudDetectionService, "maxBalancePercentage", 0.90);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
    }

    @Test
    void fiftyPercentTransferPassesCleanUsingPreDebitBalanceWithoutFeignCall() {
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("fraud:velocity:001")), any()))
                .thenReturn(1L);
        when(valueOperations.get("fraud:average_amount:001")).thenReturn(null);

        fraudDetectionService.checkTransaction(Map.of(
                "transactionId", "tx-50pct",
                "senderAccountNumber", "001",
                "amount", "500.00",
                "senderBalance", "1000.00"
        ));

        verify(accountServiceClient, never()).getBalance(anyString());
        verify(kafkaTemplate).send(eq("fraud.check.clean"), eq("tx-50pct"), any());
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("fraud:average_amount:001")), eq("500.00"));
    }

    @Test
    void hundredPercentDrainDoesNotBypassNinetyPercentRuleAndDoesNotPoisonAverage() {
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("fraud:velocity:001")), any()))
                .thenReturn(1L);
        when(valueOperations.get("fraud:average_amount:001")).thenReturn("100.00");

        fraudDetectionService.checkTransaction(Map.of(
                "transactionId", "tx-drain",
                "senderAccountNumber", "001",
                "amount", "1000.00",
                "senderBalance", "1000.00"
        ));

        verify(kafkaTemplate).send(eq("verification.required"), eq("tx-drain"), any());
        verify(redisTemplate, never()).execute(
                any(RedisScript.class), eq(List.of("fraud:average_amount:001")), any());
    }

    @Test
    void fallbackReconstructsPreDebitBalanceWhenSenderBalanceOmitted() {
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("fraud:velocity:001")), any()))
                .thenReturn(1L);
        when(valueOperations.get("fraud:average_amount:001")).thenReturn("500.00");
        // Post-debit balance is 50 for a 950 transfer => pre-debit was 1000 (>90%)
        when(accountServiceClient.getBalance("001")).thenReturn(new BigDecimal("50.00"));

        fraudDetectionService.checkTransaction(Map.of(
                "transactionId", "tx-fallback",
                "senderAccountNumber", "001",
                "amount", "950.00"
        ));

        verify(kafkaTemplate, times(1))
                .send(eq("verification.required"), eq("tx-fallback"), payloadCaptor.capture());
        assertEquals("Transaction exceeds 90% of account balance", payloadCaptor.getValue().get("reason"));
    }
}
