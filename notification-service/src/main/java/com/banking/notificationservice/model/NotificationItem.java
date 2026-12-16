package com.banking.notificationservice.model;

import java.time.Instant;

public record NotificationItem(
        String id,
        String accountNumber,
        String category,
        String subject,
        String message,
        String otp,
        Instant createdAt
) {
}
