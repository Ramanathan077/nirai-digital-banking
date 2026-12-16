package com.banking.notificationservice.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NotificationServiceTest {

    private final NotificationService notificationService = new NotificationService();

    @Test
    void handlesMissingOptionalAmountAndReasonWithoutNullPointerException() {
        Map<String, Object> paymentFailed = new HashMap<>();
        paymentFailed.put("accountNumber", "000000000001");
        paymentFailed.put("amount", null);
        paymentFailed.put("reason", "Bank declined");

        assertDoesNotThrow(() -> notificationService.consumePaymentFailed(paymentFailed));
        org.junit.jupiter.api.Assertions.assertEquals(1,
                notificationService.getRecentNotifications("000000000001").size());
    }

    @Test
    void throwsIllegalArgumentWhenRequiredAccountMissing() {
        Map<String, Object> invalid = new HashMap<>();
        invalid.put("amount", "50.00");

        assertThrows(IllegalArgumentException.class,
                () -> notificationService.consumeFraudDetected(invalid));
    }
}
