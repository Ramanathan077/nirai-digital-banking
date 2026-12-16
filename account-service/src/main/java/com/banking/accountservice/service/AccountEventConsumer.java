package com.banking.accountservice.service;

import com.banking.accountservice.exception.AccountNotActiveException;
import com.banking.accountservice.exception.AccountNotFoundException;
import com.banking.accountservice.exception.InvalidAmountException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
@RequiredArgsConstructor
public class AccountEventConsumer {

    private static final String TRANSACTION_CREDIT_FAILED_TOPIC = "transaction.credit.failed";

    private final AccountService accountService;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    // Single consumer across account topics avoids multi-consumer thread and memory overhead
    @KafkaListener(topics = {"transaction.completed", "payment.completed", "fraud.detected"})
    public void onAccountEvent(@Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
                               @Payload Map<String, Object> payload) {
        switch (topic) {
            case "transaction.completed" -> consumeTransactionCompleted(payload);
            case "payment.completed" -> consumePaymentCompleted(payload);
            case "fraud.detected" -> consumeFraudDetected(payload);
            default -> log.warn("Ignoring unexpected account topic: {}", topic);
        }
    }

    // Consume transaction.completed event from Kafka - idempotently credits receiver account
    public void consumeTransactionCompleted(@Payload Map<String, Object> payload) {
        String transactionId = extractString(payload, "transactionId");
        String receiverAccount = extractString(payload, "receiverAccountNumber");
        Object amountObj = payload.get("amount");

        if (transactionId == null || receiverAccount == null || amountObj == null) {
            throw new IllegalArgumentException("Invalid transaction.completed payload: " + payload);
        }

        BigDecimal amount;
        try {
            amount = new BigDecimal(amountObj.toString());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid amount in transaction.completed payload: " + amountObj, ex);
        }

        try {
            log.info("Crediting account: {} amount: {} for transaction: {}",
                    receiverAccount, amount, transactionId);
            accountService.creditReceiverForTransaction(transactionId, receiverAccount, amount);
        } catch (AccountNotFoundException | AccountNotActiveException | InvalidAmountException ex) {
            log.error("Permanent failure crediting receiver {} for transaction {}: {}. Triggering compensation.",
                    receiverAccount, transactionId, ex.getMessage());
            publishCreditFailed(transactionId, receiverAccount, amount, ex.getMessage());
        }
    }

    // Consume payment.completed event from Kafka - idempotently credits funded account
    public void consumePaymentCompleted(@Payload Map<String, Object> payload) {
        String paymentId = extractString(payload, "paymentId");
        String accountNumber = extractString(payload, "accountNumber");
        Object amountObj = payload.get("amount");

        if (paymentId == null || accountNumber == null || amountObj == null) {
            throw new IllegalArgumentException("Invalid payment.completed payload: " + payload);
        }

        BigDecimal amount;
        try {
            amount = new BigDecimal(amountObj.toString());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid amount in payment.completed payload: " + amountObj, ex);
        }

        try {
            log.info("Crediting account: {} amount: {} for payment: {}",
                    accountNumber, amount, paymentId);
            accountService.creditReceiverForTransaction("pay:" + paymentId, accountNumber, amount);
        } catch (AccountNotFoundException | AccountNotActiveException | InvalidAmountException ex) {
            log.error("Permanent failure crediting account {} for payment {}: {}",
                    accountNumber, paymentId, ex.getMessage());
        }
    }

    // Consume fraud.detected event from Kafka - blocks the flagged account
    public void consumeFraudDetected(@Payload Map<String, Object> payload) {
        String accountNumber = extractString(payload, "accountNumber");
        if (accountNumber == null) {
            throw new IllegalArgumentException("Missing accountNumber in fraud.detected payload: " + payload);
        }

        try {
            log.info("Fraud detected - blocking account: {}", accountNumber);
            accountService.blockAccount(accountNumber);
        } catch (AccountNotFoundException | AccountNotActiveException ex) {
            log.warn("Skipping block for account {}: {}", accountNumber, ex.getMessage());
        }
    }

    private void publishCreditFailed(
            String transactionId, String receiverAccount, BigDecimal amount, String reason) {
        Map<String, Object> failedEvent = new HashMap<>();
        failedEvent.put("transactionId", transactionId);
        failedEvent.put("receiverAccountNumber", receiverAccount);
        failedEvent.put("amount", amount);
        failedEvent.put("reason", reason);
        try {
            kafkaTemplate.send(TRANSACTION_CREDIT_FAILED_TOPIC, transactionId, failedEvent)
                    .get(5, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish transaction.credit.failed for " + transactionId, ex);
        }
    }

    private String extractString(Map<String, Object> payload, String key) {
        Object val = payload.get(key);
        if (val == null) {
            return null;
        }
        String str = val.toString();
        return str.isBlank() ? null : str;
    }
}
