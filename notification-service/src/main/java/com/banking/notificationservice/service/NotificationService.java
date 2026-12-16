package com.banking.notificationservice.service;

import com.banking.notificationservice.model.NotificationItem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;

@Service
@Slf4j
public class NotificationService {

    private static final int MAX_RECENT_ITEMS = 100;

    private final ConcurrentLinkedDeque<NotificationItem> recentNotifications = new ConcurrentLinkedDeque<>();
    private final JavaMailSender mailSender;

    @Value("${notification.mail.enabled:false}")
    private boolean mailEnabled;

    @Value("${notification.mail.from:no-reply@niraibanking.local}")
    private String mailFrom;

    @Value("${notification.mail.fallback-recipient:}")
    private String fallbackRecipient;

    @Autowired
    public NotificationService(ObjectProvider<JavaMailSender> mailSenderProvider) {
        this.mailSender = mailSenderProvider.getIfAvailable();
    }

    public NotificationService() {
        this.mailSender = null;
    }

    public List<NotificationItem> getRecentNotifications(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            return List.copyOf(recentNotifications);
        }
        String target = accountNumber.trim();
        return recentNotifications.stream()
                .filter(item -> target.equals(item.accountNumber()))
                .toList();
    }

    public List<NotificationItem> getRecentNotificationsForAccounts(Collection<String> accountNumbers) {
        if (accountNumbers == null || accountNumbers.isEmpty()) {
            return List.of();
        }
        Set<String> allowed = Set.copyOf(accountNumbers);
        return recentNotifications.stream()
                .filter(item -> allowed.contains(item.accountNumber()))
                .toList();
    }

    @KafkaListener(topics = {
            "transaction.otp.generated",
            "transaction.completed",
            "fraud.detected",
            "transaction.refunded",
            "payment.completed",
            "payment.failed"
    })
    public void onBankingEvent(@Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
                               @Payload Map<String, Object> payload) {
        switch (topic) {
            case "transaction.otp.generated" -> consumeOtpGenerated(payload);
            case "transaction.completed" -> consumeTransactionCompleted(payload);
            case "fraud.detected" -> consumeFraudDetected(payload);
            case "transaction.refunded" -> consumeTransactionRefunded(payload);
            case "payment.completed" -> consumePaymentCompleted(payload);
            case "payment.failed" -> consumePaymentFailed(payload);
            default -> log.warn("Ignoring unexpected notification topic: {}", topic);
        }
    }

    public void consumeOtpGenerated(@Payload Map<String, Object> payload) {
        String accountNumber = requireString(payload, "accountNumber", "transaction.otp.generated");
        String otp = requireString(payload, "otp", "transaction.otp.generated");
        String amount = extractStringOrDefault(payload, "amount", "0.00");
        String reason = extractStringOrDefault(payload, "reason", "Suspicious activity");

        sendAlert(
                accountNumber,
                "OTP_VERIFICATION",
                "Transaction Verification Required",
                String.format(
                        "Suspicious activity detected on your account. Reason: %s. "
                                + "A transaction of %s is pending verification. "
                                + "Your OTP is %s and valid for 5 minutes. If this wasn't you, ignore this message.",
                        reason, amount, otp),
                otp
        );
    }

    public void consumeTransactionCompleted(@Payload Map<String, Object> payload) {
        String senderAccount = requireString(payload, "senderAccountNumber", "transaction.completed");
        String receiverAccount = requireString(payload, "receiverAccountNumber", "transaction.completed");
        String amount = extractStringOrDefault(payload, "amount", "0.00");

        sendAlert(
                senderAccount,
                "TRANSACTION_DEBIT",
                "Debit Alert",
                String.format("%s debited from account %s", amount, senderAccount),
                null
        );

        sendAlert(
                receiverAccount,
                "TRANSACTION_CREDIT",
                "Credit Alert",
                String.format("%s credited to account %s", amount, receiverAccount),
                null
        );
    }

    public void consumeFraudDetected(@Payload Map<String, Object> payload) {
        String accountNumber = requireString(payload, "accountNumber", "fraud.detected");
        String reason = extractStringOrDefault(payload, "reason", "Security policy violation");

        sendAlert(
                accountNumber,
                "FRAUD_ALERT",
                "Suspicious Activity Detected",
                String.format(
                        "Your account %s has been blocked. Reason: %s. Please contact your bank immediately.",
                        accountNumber, reason),
                null
        );
    }

    public void consumeTransactionRefunded(@Payload Map<String, Object> payload) {
        String senderAccount = requireString(payload, "senderAccountNumber", "transaction.refunded");
        String amount = extractStringOrDefault(payload, "amount", "0.00");
        String reason = extractStringOrDefault(payload, "reason", "Transaction cancelled");

        sendAlert(
                senderAccount,
                "TRANSACTION_REFUND",
                "Refund Processed",
                String.format(
                        "Your transaction of %s was cancelled (%s). %s has been refunded to account %s",
                        amount, reason, amount, senderAccount),
                null
        );
    }

    public void consumePaymentCompleted(@Payload Map<String, Object> payload) {
        String accountNumber = requireString(payload, "accountNumber", "payment.completed");
        String amount = extractStringOrDefault(payload, "amount", "0.00");
        String razorpayPaymentId = extractStringOrDefault(payload, "razorpayPaymentId", "N/A");

        sendAlert(
                accountNumber,
                "PAYMENT_COMPLETED",
                "Payment Successful",
                String.format("Payment of %s is completed. Razorpay ID: %s", amount, razorpayPaymentId),
                null
        );
    }

    public void consumePaymentFailed(@Payload Map<String, Object> payload) {
        String accountNumber = requireString(payload, "accountNumber", "payment.failed");
        String amount = extractStringOrDefault(payload, "amount", "0.00");
        String reason = extractStringOrDefault(payload, "reason", "Unknown reason");

        sendAlert(
                accountNumber,
                "PAYMENT_FAILED",
                "Payment Failed",
                String.format(
                        "Your payment of %s could not be processed (%s). Please try again or contact support.",
                        amount, reason),
                null
        );
    }

    private String requireString(Map<String, Object> payload, String key, String topic) {
        Object val = payload.get(key);
        if (val == null || val.toString().isBlank()) {
            throw new IllegalArgumentException("Missing '" + key + "' in " + topic + " payload: " + payload);
        }
        return val.toString();
    }

    private String extractStringOrDefault(Map<String, Object> payload, String key, String defaultVal) {
        Object val = payload.get(key);
        if (val == null) {
            return defaultVal;
        }
        String str = val.toString();
        return str.isBlank() ? defaultVal : str;
    }

    private void sendAlert(String accountNumber, String category, String subject, String message, String otp) {
        NotificationItem item = new NotificationItem(
                UUID.randomUUID().toString(),
                accountNumber,
                category,
                subject,
                message,
                otp,
                Instant.now()
        );
        recentNotifications.addFirst(item);
        while (recentNotifications.size() > MAX_RECENT_ITEMS) {
            recentNotifications.pollLast();
        }

        log.info("================ NOTIFICATION ALERT ================");
        log.info("Account : {}", accountNumber);
        log.info("Subject : {}", subject);
        log.info("Message : {}", message);
        log.info("====================================================");

        if (mailEnabled && mailSender != null && fallbackRecipient != null && !fallbackRecipient.isBlank()) {
            try {
                SimpleMailMessage email = new SimpleMailMessage();
                email.setFrom(mailFrom);
                email.setTo(fallbackRecipient.trim());
                email.setSubject("[Nirai Banking] " + subject + " (" + accountNumber + ")");
                email.setText(message);
                mailSender.send(email);
            } catch (Exception ex) {
                log.warn("Optional email alert failed for account {}: {}", accountNumber, ex.getMessage());
            }
        }
    }
}
