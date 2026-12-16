package com.banking.ledgerservice.repository;

import com.banking.ledgerservice.entity.LedgerJournal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LedgerJournalRepository extends JpaRepository<LedgerJournal, String> {

    boolean existsByIdempotencyKey(String idempotencyKey);

    @Query("SELECT j.idempotencyKey FROM LedgerJournal j WHERE j.idempotencyKey IN :keys")
    List<String> findExistingIdempotencyKeys(@Param("keys") Collection<String> keys);

    Optional<LedgerJournal> findByIdempotencyKey(String idempotencyKey);

    List<LedgerJournal> findByReferenceIdOrderByCreatedAtAsc(String referenceId);

    List<LedgerJournal> findTop100ByOrderByCreatedAtDesc();
}
