package com.banking.transactionservice.service;

import com.banking.transactionservice.entity.OutboxEvent;
import com.banking.transactionservice.entity.OutboxStatus;
import com.banking.transactionservice.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxServiceTest {

    @Mock
    private OutboxEventRepository outboxRepository;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    private OutboxService outboxService;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager noOpTx = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
        outboxService = new OutboxService(
                outboxRepository,
                kafkaTemplate,
                new ObjectMapper(),
                new TransactionTemplate(noOpTx));
    }

    @Test
    void failedPublishSchedulesBackoffAndSubsequentRelayRecoversToSent() {
        OutboxEvent event = new OutboxEvent();
        event.setId("outbox-1");
        event.setTopic("transaction.completed");
        event.setEventKey("tx-1");
        event.setPayloadJson("{\"transactionId\":\"tx-1\"}");
        event.setStatus(OutboxStatus.PENDING);
        event.setAttempts(0);

        when(outboxRepository.findById("outbox-1")).thenReturn(Optional.of(event));
        when(outboxRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> inv.getArgument(0));

        CompletableFuture<org.springframework.kafka.support.SendResult<String, Object>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("Broker temporarily down"));
        when(kafkaTemplate.send(eq("transaction.completed"), eq("tx-1"), any())).thenReturn(failed);

        outboxService.dispatchEvent(event);
        assertEquals(OutboxStatus.PENDING, event.getStatus());
        assertEquals(1, event.getAttempts());

        when(kafkaTemplate.send(eq("transaction.completed"), eq("tx-1"), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(outboxRepository.markSentIfPending(eq("outbox-1"), any(LocalDateTime.class))).thenReturn(1);

        outboxService.dispatchEvent(event);
        verify(outboxRepository).markSentIfPending(eq("outbox-1"), any(LocalDateTime.class));
    }
}
