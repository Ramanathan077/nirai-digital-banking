package com.banking.transactionservice.repository;

import com.banking.transactionservice.entity.Transaction;
import com.banking.transactionservice.entity.TransactionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TransactionRepository extends JpaRepository<Transaction, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Transaction t WHERE t.id = :id")
    Optional<Transaction> findByIdForUpdate(@Param("id") String id);

    @Query("SELECT t FROM Transaction t WHERE t.senderAccountNumber = :accountNumber "
            + "OR (t.receiverAccountNumber = :accountNumber "
            + "AND t.status = com.banking.transactionservice.entity.TransactionStatus.COMPLETED) "
            + "ORDER BY t.createdAt DESC")
    List<Transaction> findAccountHistoryOrderByCreatedAtDesc(@Param("accountNumber") String accountNumber);

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t "
            + "WHERE t.senderAccountNumber = :accountNumber "
            + "AND t.createdAt >= :startOfDay "
            + "AND t.status IN :activeStatuses")
    BigDecimal sumAmountBySenderSince(
            @Param("accountNumber") String accountNumber,
            @Param("startOfDay") LocalDateTime startOfDay,
            @Param("activeStatuses") Collection<TransactionStatus> activeStatuses);

    List<Transaction> findByStatusAndCreatedAtBefore(TransactionStatus status, LocalDateTime cutoff);

    List<Transaction> findTop100ByOrderByCreatedAtDesc();
}
