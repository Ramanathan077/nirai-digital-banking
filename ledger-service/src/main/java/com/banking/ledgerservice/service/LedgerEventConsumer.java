package com.banking.ledgerservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class LedgerEventConsumer {

    private final LedgerService ledgerService;

    @KafkaListener(topics = {
            "transaction.initiated",
            "transaction.completed",
            "transaction.refunded",
            "payment.completed"
    })
    public void onLedgerEvent(
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Payload Map<String, Object> payload) {
        switch (topic) {
            case "transaction.initiated" -> handleTransferInitiated(payload);
            case "transaction.completed" -> handleTransferCompleted(payload);
            case "transaction.refunded" -> handleTransferRefunded(payload);
            case "payment.completed" -> handlePaymentCompleted(payload);
            default -> log.debug("Ignoring unrelated ledger topic: {}", topic);
        }
    }

    private void handleTransferInitiated(Map<String, Object> payload) {
        String txId = requireString(payload, "transactionId", "transaction.initiated");
        String sender = requireString(payload, "senderAccountNumber", "transaction.initiated");
        BigDecimal amount = requireAmount(payload, "transaction.initiated");
        String description = extractOptional(payload, "description");
        ledgerService.recordTransferHold(txId, sender, amount, description);
    }

    private void handleTransferCompleted(Map<String, Object> payload) {
        String txId = requireString(payload, "transactionId", "transaction.completed");
        String receiver = requireString(payload, "receiverAccountNumber", "transaction.completed");
        BigDecimal amount = requireAmount(payload, "transaction.completed");
        String description = extractOptional(payload, "description");
        ledgerService.recordTransferSettled(txId, receiver, amount, description);
    }

    private void handleTransferRefunded(Map<String, Object> payload) {
        String txId = requireString(payload, "transactionId", "transaction.refunded");
        String sender = requireString(payload, "senderAccountNumber", "transaction.refunded");
        BigDecimal amount = requireAmount(payload, "transaction.refunded");
        String reason = extractOptional(payload, "reason");
        ledgerService.recordTransferReversal(txId, sender, amount, reason);
    }

    private void handlePaymentCompleted(Map<String, Object> payload) {
        String paymentId = requireString(payload, "paymentId", "payment.completed");
        String accountNumber = requireString(payload, "accountNumber", "payment.completed");
        BigDecimal amount = requireAmount(payload, "amount", "payment.completed");
        String razorpayPaymentId = extractOptional(payload, "razorpayPaymentId");
        ledgerService.recordPaymentSettled(paymentId, accountNumber, amount, razorpayPaymentId);
    }

    private String requireString(Map<String, Object> payload, String key, String topic) {
        Object val = payload.get(key);
        if (val == null || val.toString().isBlank()) {
            throw new IllegalArgumentException("Missing '" + key + "' in " + topic + " payload");
        }
        return val.toString().trim();
    }

    private BigDecimal requireAmount(Map<String, Object> payload, String topic) {
        return requireAmount(payload, "amount", topic);
    }

    private BigDecimal requireAmount(Map<String, Object> payload, String key, String topic) {
        Object val = payload.get(key);
        if (val == null) {
            throw new IllegalArgumentException("Missing '" + key + "' in " + topic + " payload");
        }
        try {
            return new BigDecimal(val.toString());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid amount in " + topic + ": " + val, ex);
        }
    }

    private String extractOptional(Map<String, Object> payload, String key) {
        Object val = payload.get(key);
        return val == null ? null : val.toString();
    }
}
