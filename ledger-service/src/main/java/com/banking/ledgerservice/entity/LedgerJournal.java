package com.banking.ledgerservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(
        name = "ledger_journals",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_ledger_journals_idempotency", columnNames = "idempotency_key")
        },
        indexes = {
                @Index(name = "idx_ledger_journals_ref", columnList = "reference_id"),
                @Index(name = "idx_ledger_journals_created", columnList = "created_at")
        }
)
@Data
@NoArgsConstructor
public class LedgerJournal {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(name = "idempotency_key", nullable = false, length = 190)
    private String idempotencyKey;

    @Column(name = "reference_id", nullable = false, length = 128)
    private String referenceId;

    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;

    @Column(length = 255)
    private String description;

    @Column(name = "total_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal totalAmount;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
