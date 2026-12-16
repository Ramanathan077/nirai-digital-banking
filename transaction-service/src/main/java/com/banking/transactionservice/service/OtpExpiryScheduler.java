package com.banking.transactionservice.service;

import com.banking.transactionservice.entity.Transaction;
import com.banking.transactionservice.entity.TransactionStatus;
import com.banking.transactionservice.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Periodically checks for PENDING_VERIFICATION transactions whose OTP has expired
 * without user interaction and compensates the sender automatically.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class OtpExpiryScheduler {

    private static final long OTP_TTL_MINUTES = 5L;

    private final TransactionRepository transactionRepository;
    private final TransactionService transactionService;

    @Scheduled(fixedDelayString = "${verification.expiry-check-ms:60000}")
    public void refundExpiredVerifications() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(OTP_TTL_MINUTES);
        List<Transaction> candidates = transactionRepository.findByStatusAndCreatedAtBefore(
                TransactionStatus.PENDING_VERIFICATION, cutoff);

        for (Transaction tx : candidates) {
            try {
                transactionService.expirePendingVerification(tx.getId());
            } catch (Exception ex) {
                log.error("Failed to expire pending verification for transaction {}: {}",
                        tx.getId(), ex.getMessage());
            }
        }
    }
}
