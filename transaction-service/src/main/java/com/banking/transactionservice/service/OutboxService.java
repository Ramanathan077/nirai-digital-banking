package com.banking.transactionservice.service;

import com.banking.transactionservice.entity.OutboxEvent;
import com.banking.transactionservice.entity.OutboxStatus;
import com.banking.transactionservice.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
@RequiredArgsConstructor
public class OutboxService {

    private static final int MAX_ATTEMPTS = 10;
    private static final long SENT_RETENTION_HOURS = 6L;

    private final OutboxEventRepository outboxRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final ExecutorService dispatchExecutor = createDispatchExecutor();

    private static ExecutorService createDispatchExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 2, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(64),
                r -> {
                    Thread t = new Thread(r, "tx-outbox-dispatch");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    @PreDestroy
    public void shutdown() {
        dispatchExecutor.shutdownNow();
    }

    public OutboxEvent enqueueAndScheduleAfterCommit(String topic, String key, Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox payload for topic=" + topic, ex);
        }

        OutboxEvent event = new OutboxEvent();
        event.setTopic(topic);
        event.setEventKey(key);
        event.setPayloadJson(json);
        event.setStatus(OutboxStatus.PENDING);
        event.setAttempts(0);
        event.setNextRetryAt(LocalDateTime.now());
        OutboxEvent saved = outboxRepository.save(event);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchExecutor.execute(() -> dispatchEvent(saved));
                }
            });
        } else {
            dispatchExecutor.execute(() -> dispatchEvent(saved));
        }
        return saved;
    }

    @Scheduled(fixedDelay = 3000)
    public void relayPendingEvents() {
        List<OutboxEvent> due = outboxRepository.findTop20ByStatusAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
                OutboxStatus.PENDING, LocalDateTime.now());
        for (OutboxEvent event : due) {
            dispatchEvent(event);
        }
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    public void compactSentEvents() {
        LocalDateTime cutoff = LocalDateTime.now().minusHours(SENT_RETENTION_HOURS);
        Integer deleted = transactionTemplate.execute(status ->
                outboxRepository.deleteCompletedBefore(OutboxStatus.SENT, cutoff));
        if (deleted != null && deleted > 0) {
            log.info("Compacted {} historical SENT outbox rows older than {}h", deleted, SENT_RETENTION_HOURS);
        }
    }

    void dispatchEvent(OutboxEvent event) {
        if (event.getStatus() != OutboxStatus.PENDING) {
            return;
        }
        try {
            Map<String, Object> payload = objectMapper.readValue(
                    event.getPayloadJson(), new TypeReference<>() {});
            kafkaTemplate.send(event.getTopic(), event.getEventKey(), payload)
                    .get(5, TimeUnit.SECONDS);

            LocalDateTime sentAt = LocalDateTime.now();
            transactionTemplate.executeWithoutResult(status ->
                    outboxRepository.markSentIfPending(event.getId(), sentAt));
        } catch (Exception ex) {
            String errMsg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            if (errMsg.length() > 240) {
                errMsg = errMsg.substring(0, 240);
            }
            final String truncatedError = errMsg;
            transactionTemplate.executeWithoutResult(status -> outboxRepository.findById(event.getId()).ifPresent(found -> {
                if (found.getStatus() != OutboxStatus.PENDING) {
                    return;
                }
                int nextAttempt = found.getAttempts() + 1;
                found.setAttempts(nextAttempt);
                found.setLastError(truncatedError);
                if (nextAttempt >= MAX_ATTEMPTS) {
                    found.setStatus(OutboxStatus.FAILED);
                } else {
                    long backoffSeconds = Math.min(60, 1L << Math.min(nextAttempt, 5));
                    found.setNextRetryAt(LocalDateTime.now().plusSeconds(backoffSeconds));
                }
                outboxRepository.save(found);
            }));
            log.warn("Outbox delivery failed for id={} topic={} (will retry): {}",
                    event.getId(), event.getTopic(), truncatedError);
        }
    }

    @Transactional
    public Map<String, Object> createSimulatedRetryProbe() {
        OutboxEvent event = new OutboxEvent();
        event.setTopic("ledger.outbox.probe");
        event.setEventKey("probe-" + UUID.randomUUID());
        event.setPayloadJson("{\"probe\":true,\"source\":\"chaos-proof-lab\"}");
        event.setStatus(OutboxStatus.PENDING);
        event.setAttempts(1);
        event.setLastError("Simulated Kafka broker timeout (Proof Lab)");
        event.setNextRetryAt(LocalDateTime.now().plusSeconds(1));
        OutboxEvent saved = outboxRepository.save(event);
        return toSummaryMap(saved);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getEventById(String id) {
        return outboxRepository.findById(id)
                .map(this::toSummaryMap)
                .orElse(Map.of("id", id, "status", "UNKNOWN"));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getStatusSummary() {
        long pending = 0L;
        long sent = 0L;
        long failed = 0L;
        for (Object[] row : outboxRepository.countGroupedByStatus()) {
            OutboxStatus st = (OutboxStatus) row[0];
            long cnt = ((Number) row[1]).longValue();
            if (st == OutboxStatus.PENDING) pending = cnt;
            else if (st == OutboxStatus.SENT) sent = cnt;
            else if (st == OutboxStatus.FAILED) failed = cnt;
        }

        Map<String, Object> summary = new LinkedHashMap<>(6);
        summary.put("pendingCount", pending);
        summary.put("sentCount", sent);
        summary.put("failedCount", failed);
        summary.put("totalCount", pending + sent + failed);
        summary.put("recentEvents", outboxRepository.findRecentSummaries(PageRequest.of(0, 15)).stream()
                .map(this::toSummaryMap)
                .toList());
        return summary;
    }

    private Map<String, Object> toSummaryMap(OutboxEvent event) {
        return buildSummaryMap(
                event.getId(),
                event.getTopic(),
                event.getEventKey(),
                event.getStatus().name(),
                event.getAttempts(),
                event.getLastError(),
                event.getCreatedAt(),
                event.getSentAt());
    }

    private Map<String, Object> toSummaryMap(OutboxEventRepository.OutboxSummaryView view) {
        return buildSummaryMap(
                view.getId(),
                view.getTopic(),
                view.getEventKey(),
                view.getStatus().name(),
                view.getAttempts(),
                view.getLastError(),
                view.getCreatedAt(),
                view.getSentAt());
    }

    private Map<String, Object> buildSummaryMap(
            String id,
            String topic,
            String eventKey,
            String status,
            int attempts,
            String lastError,
            LocalDateTime createdAt,
            LocalDateTime sentAt) {
        Map<String, Object> map = new LinkedHashMap<>(10);
        map.put("id", id);
        map.put("topic", topic);
        map.put("eventKey", eventKey);
        map.put("status", status);
        map.put("attempts", attempts);
        map.put("lastError", lastError != null ? lastError : "");
        map.put("createdAt", createdAt != null ? createdAt.toString() : "");
        map.put("sentAt", sentAt != null ? sentAt.toString() : "");
        return map;
    }
}
