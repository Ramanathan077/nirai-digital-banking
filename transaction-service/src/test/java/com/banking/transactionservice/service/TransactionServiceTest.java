package com.banking.transactionservice.service;

import com.banking.transactionservice.client.AccountServiceClient;
import com.banking.transactionservice.dto.AccountSummaryDto;
import com.banking.transactionservice.dto.TransactionResponse;
import com.banking.transactionservice.dto.TransferRequest;
import com.banking.transactionservice.entity.Transaction;
import com.banking.transactionservice.entity.TransactionStatus;
import com.banking.transactionservice.entity.TransactionType;
import com.banking.transactionservice.event.TransactionInitiatedEvent;
import com.banking.transactionservice.exception.ExternalServiceException;
import com.banking.transactionservice.exception.InvalidTransactionException;
import com.banking.transactionservice.exception.InvalidTransactionStateException;
import com.banking.transactionservice.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AccountServiceClient accountServiceClient;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private TransactionTemplate transactionTemplate;
    private TransactionService transactionService;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager noOpTxManager = new PlatformTransactionManager() {
            @Override
            public org.springframework.transaction.TransactionStatus getTransaction(
                    TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(org.springframework.transaction.TransactionStatus status) {
            }

            @Override
            public void rollback(org.springframework.transaction.TransactionStatus status) {
            }
        };
        transactionTemplate = new TransactionTemplate(noOpTxManager);
        transactionService = new TransactionService(
                transactionRepository, accountServiceClient, kafkaTemplate, redisTemplate, transactionTemplate);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    void transferRejectsSelfTransferAndDailyLimitExceeded() {
        TransferRequest selfReq = new TransferRequest("001", "001", new BigDecimal("100.00"), "self");
        assertThrows(InvalidTransactionException.class, () -> transactionService.transfer(selfReq));

        AccountSummaryDto sender = activeAccount("001", "5000.00", "1000.00");
        when(accountServiceClient.getAccount("001")).thenReturn(sender);
        when(transactionRepository.sumAmountBySenderSince(eq("001"), any(), any()))
                .thenReturn(new BigDecimal("900.00"));

        TransferRequest overLimitReq = new TransferRequest("001", "002", new BigDecimal("200.00"), "over limit");
        assertThrows(InvalidTransactionException.class, () -> transactionService.transfer(overLimitReq));
        verify(accountServiceClient, never()).deductBalance(anyString(), any());
    }

    @Test
    void transferPropagatesPreDebitBalanceAndCompensatesIfKafkaFails() {
        AccountSummaryDto sender = activeAccount("001", "1000.00", "100000.00");
        AccountSummaryDto receiver = activeAccount("002", "500.00", "100000.00");
        when(accountServiceClient.getAccount("001")).thenReturn(sender);
        when(accountServiceClient.getAccount("002")).thenReturn(receiver);
        when(transactionRepository.sumAmountBySenderSince(eq("001"), any(), any())).thenReturn(BigDecimal.ZERO);
        when(accountServiceClient.deductBalance("001", new BigDecimal("500.00")))
                .thenReturn(ResponseEntity.ok().header("X-Previous-Balance", "1000.00").body("ok"));

        Transaction saved = new Transaction();
        saved.setId("tx-1");
        saved.setSenderAccountNumber("001");
        saved.setReceiverAccountNumber("002");
        saved.setAmount(new BigDecimal("500.00"));
        saved.setType(TransactionType.TRANSFER);
        saved.setStatus(TransactionStatus.PROCESSING);
        when(transactionRepository.save(any(Transaction.class))).thenReturn(saved);
        when(transactionRepository.findByIdForUpdate("tx-1")).thenReturn(Optional.of(saved));

        CompletableFuture<org.springframework.kafka.support.SendResult<String, Object>> failedFuture =
                new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Kafka unavailable"));
        when(kafkaTemplate.send(eq("transaction.initiated"), eq("tx-1"), any())).thenReturn(failedFuture);

        TransferRequest req = new TransferRequest("001", "002", new BigDecimal("500.00"), "test");
        assertThrows(ExternalServiceException.class, () -> transactionService.transfer(req));

        ArgumentCaptor<TransactionInitiatedEvent> eventCaptor =
                ArgumentCaptor.forClass(TransactionInitiatedEvent.class);
        verify(kafkaTemplate).send(eq("transaction.initiated"), eq("tx-1"), eventCaptor.capture());
        assertEquals(new BigDecimal("1000.00"), eventCaptor.getValue().getSenderBalance());

        verify(accountServiceClient).creditBalance("001", new BigDecimal("500.00"));
        assertEquals(TransactionStatus.FAILED, saved.getStatus());
    }

    @Test
    void verifyOtpRejectsNonPendingTransactionToPreventRepeatedRefunds() {
        Transaction completedTx = new Transaction();
        completedTx.setId("tx-completed");
        completedTx.setSenderAccountNumber("001");
        completedTx.setAmount(new BigDecimal("100.00"));
        completedTx.setStatus(TransactionStatus.COMPLETED);

        when(transactionRepository.findByIdForUpdate("tx-completed")).thenReturn(Optional.of(completedTx));

        assertThrows(InvalidTransactionStateException.class,
                () -> transactionService.verifyOtp("tx-completed", "123456"));
        verify(accountServiceClient, never()).creditBalance(anyString(), any());
    }

    @Test
    void verifyOtpWrongCodeRefundsAndEmitsFraudDetected() {
        Transaction pendingTx = new Transaction();
        pendingTx.setId("tx-pending");
        pendingTx.setSenderAccountNumber("001");
        pendingTx.setReceiverAccountNumber("002");
        pendingTx.setAmount(new BigDecimal("300.00"));
        pendingTx.setStatus(TransactionStatus.PENDING_VERIFICATION);

        when(transactionRepository.findByIdForUpdate("tx-pending")).thenReturn(Optional.of(pendingTx));
        when(valueOperations.get("verification:otp:tx-pending")).thenReturn("654321");
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        TransactionResponse resp = transactionService.verifyOtp("tx-pending", "000000");

        assertEquals(TransactionStatus.FLAGGED, resp.getStatus());
        verify(accountServiceClient).creditBalance("001", new BigDecimal("300.00"));
        verify(kafkaTemplate).send(eq("fraud.detected"), eq("001"), any());
        verify(kafkaTemplate).send(eq("transaction.refunded"), eq("tx-pending"), any());
        verify(redisTemplate).delete("verification:otp:tx-pending");
    }

    @Test
    void idempotencyKeyReturnsExistingTransactionWithoutDoubleDebit() {
        Transaction existing = new Transaction();
        existing.setId("tx-existing");
        existing.setSenderAccountNumber("001");
        existing.setReceiverAccountNumber("002");
        existing.setAmount(new BigDecimal("150.00"));
        existing.setStatus(TransactionStatus.COMPLETED);

        when(valueOperations.get("transaction:idempotency:idem-123")).thenReturn("tx-existing");
        when(transactionRepository.findById("tx-existing")).thenReturn(Optional.of(existing));

        TransferRequest req = new TransferRequest("001", "002", new BigDecimal("150.00"), "retry");
        TransactionResponse resp = transactionService.transfer(req, "idem-123");

        assertEquals("tx-existing", resp.getId());
        verify(accountServiceClient, never()).deductBalance(anyString(), any());
    }

    @Test
    void handleCreditFailureCompensatesSenderOnce() {
        Transaction completed = new Transaction();
        completed.setId("tx-fail-credit");
        completed.setSenderAccountNumber("001");
        completed.setReceiverAccountNumber("002");
        completed.setAmount(new BigDecimal("200.00"));
        completed.setStatus(TransactionStatus.COMPLETED);

        when(transactionRepository.findByIdForUpdate("tx-fail-credit")).thenReturn(Optional.of(completed));
        when(kafkaTemplate.send(eq("transaction.refunded"), eq("tx-fail-credit"), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        transactionService.handleCreditFailure("tx-fail-credit", "Receiver account closed");

        verify(accountServiceClient).creditBalance("001", new BigDecimal("200.00"));
        assertEquals(TransactionStatus.FAILED, completed.getStatus());
        verify(kafkaTemplate).send(eq("transaction.refunded"), eq("tx-fail-credit"), any());
    }

    private AccountSummaryDto activeAccount(String acctNum, String balance, String dailyLimit) {
        AccountSummaryDto dto = new AccountSummaryDto();
        dto.setAccountNumber(acctNum);
        dto.setStatus("ACTIVE");
        dto.setBalance(new BigDecimal(balance));
        dto.setDailyTransactionLimit(new BigDecimal(dailyLimit));
        return dto;
    }
}
