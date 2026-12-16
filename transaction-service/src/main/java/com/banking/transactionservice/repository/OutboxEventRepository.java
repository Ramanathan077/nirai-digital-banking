package com.banking.transactionservice.repository;

import com.banking.transactionservice.entity.OutboxEvent;
import com.banking.transactionservice.entity.OutboxStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, String> {

    interface OutboxSummaryView {
        String getId();
        String getTopic();
        String getEventKey();
        OutboxStatus getStatus();
        int getAttempts();
        String getLastError();
        LocalDateTime getCreatedAt();
        LocalDateTime getSentAt();
    }

    List<OutboxEvent> findTop20ByStatusAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
            OutboxStatus status, LocalDateTime cutoff);

    @Query("SELECT e.status, COUNT(e) FROM OutboxEvent e GROUP BY e.status")
    List<Object[]> countGroupedByStatus();

    @Query("""
           SELECT e.id AS id,
                  e.topic AS topic,
                  e.eventKey AS eventKey,
                  e.status AS status,
                  e.attempts AS attempts,
                  e.lastError AS lastError,
                  e.createdAt AS createdAt,
                  e.sentAt AS sentAt
           FROM OutboxEvent e
           ORDER BY e.createdAt DESC
           """)
    List<OutboxSummaryView> findRecentSummaries(Pageable pageable);

    @Modifying
    @Query("""
           UPDATE OutboxEvent e
           SET e.status = com.banking.transactionservice.entity.OutboxStatus.SENT,
               e.attempts = e.attempts + 1,
               e.lastError = null,
               e.sentAt = :sentAt,
               e.payloadJson = '{}'
           WHERE e.id = :id AND e.status = com.banking.transactionservice.entity.OutboxStatus.PENDING
           """)
    int markSentIfPending(@Param("id") String id, @Param("sentAt") LocalDateTime sentAt);

    @Modifying
    @Query("DELETE FROM OutboxEvent e WHERE e.status = :status AND e.sentAt IS NOT NULL AND e.sentAt < :cutoff")
    int deleteCompletedBefore(@Param("status") OutboxStatus status, @Param("cutoff") LocalDateTime cutoff);
}
