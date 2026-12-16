package com.banking.transactionservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class TransactionEventConsumer {

    private final TransactionService transactionService;

    // Single consumer across transaction saga topics reduces thread and heap footprint
    @KafkaListener(topics = {"verification.required", "fraud.check.clean", "transaction.credit.failed"})
    public void onTransactionEvent(@Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
                                   @Payload Map<String, Object> payload) {
        switch (topic) {
            case "verification.required" -> consumeVerificationRequired(payload);
            case "fraud.check.clean" -> consumeFraudCheckCleanResult(payload);
            case "transaction.credit.failed" -> consumeTransactionCreditFailed(payload);
            default -> log.warn("Ignoring unexpected transaction topic: {}", topic);
        }
    }

    // Consume verification.required - generate OTP and notify user to verify
    public void consumeVerificationRequired(@Payload Map<String, Object> payload) {
        String transactionId = extractString(payload, "transactionId");
        if (transactionId == null) {
            throw new IllegalArgumentException("Missing transactionId in verification.required payload: " + payload);
        }
        String accountNumber = extractString(payload, "accountNumber");
        String reason = extractString(payload, "reason");
        Object amount = payload.get("amount");

        transactionService.handleVerificationRequired(transactionId, accountNumber, reason, amount);
    }

    // Consume fraud.check.clean - complete transaction and credit receiver
    public void consumeFraudCheckCleanResult(@Payload Map<String, Object> payload) {
        String transactionId = extractString(payload, "transactionId");
        if (transactionId == null) {
            throw new IllegalArgumentException("Missing transactionId in fraud.check.clean payload: " + payload);
        }
        transactionService.processCleanResult(transactionId);
    }

    // Consume transaction.credit.failed - refund sender if receiver credit failed permanently
    public void consumeTransactionCreditFailed(@Payload Map<String, Object> payload) {
        String transactionId = extractString(payload, "transactionId");
        if (transactionId == null) {
            throw new IllegalArgumentException(
                    "Missing transactionId in transaction.credit.failed payload: " + payload);
        }
        String reason = extractString(payload, "reason");
        transactionService.handleCreditFailure(transactionId, reason);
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
