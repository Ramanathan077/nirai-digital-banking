package com.banking.paymentservice.controller;

import com.banking.paymentservice.dto.CreatePaymentRequest;
import com.banking.paymentservice.dto.PaymentOrderResponse;
import com.banking.paymentservice.dto.VerifyPaymentRequest;
import com.banking.paymentservice.entity.Payment;
import com.banking.paymentservice.service.OutboxService;
import com.banking.paymentservice.service.PaymentService;
import com.razorpay.RazorpayException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/payments")
@Slf4j
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;
    private final OutboxService outboxService;
    private final RestTemplate accountClient = createRestTemplate();
    @Value("${account.service.url:http://localhost:8081}") private String accountServiceUrl;

    private static RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);
        return new RestTemplate(factory);
    }

    @GetMapping("/account/{accountNumber}")
    public ResponseEntity<List<Payment>> getPaymentsForAccount(@PathVariable String accountNumber,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        requireOwnerOrAdmin(accountNumber, subject, role);
        return ResponseEntity.ok(paymentService.getPaymentsForAccount(accountNumber));
    }

    @PostMapping("/create-order")
    public ResponseEntity<PaymentOrderResponse> createPaymentOrder(
            @Valid @RequestBody CreatePaymentRequest request,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) throws RazorpayException {
        requireOwnerOrAdmin(request.getAccountNumber(), subject, role);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(paymentService.createPaymentOrder(request));
    }

    @PostMapping("/verify")
    public ResponseEntity<Payment> verifyCheckoutPayment(
            @Valid @RequestBody VerifyPaymentRequest request,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        Payment existing = paymentService.getPaymentByOrderId(request.razorpayOrderId());
        requireOwnerOrAdmin(existing.getAccountNumber(), subject, role);
        return ResponseEntity.ok(paymentService.verifyCheckoutPayment(request));
    }

    @PostMapping("/{paymentId}/demo-complete")
    public ResponseEntity<Payment> completeDemoPayment(
            @PathVariable String paymentId,
            @RequestParam(defaultValue = "COMPLETED") String outcome,
            @RequestParam(required = false) String reason,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        Payment existing = paymentService.getPaymentById(paymentId);
        requireOwnerOrAdmin(existing.getAccountNumber(), subject, role);
        boolean succeed = !"FAILED".equalsIgnoreCase(outcome);
        return ResponseEntity.ok(paymentService.completeDemoPayment(paymentId, succeed, reason));
    }

    private void requireOwnerOrAdmin(String accountNumber, String subject, String role) {
        if ((subject == null && role == null) || "ADMIN".equals(role)) return;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> account = accountClient.getForObject(
                    accountServiceUrl + "/api/v1/accounts/{accountNumber}", Map.class, accountNumber);
            if (account == null || subject == null || !subject.equalsIgnoreCase(String.valueOf(account.get("email")))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account is not associated with the signed-in user");
            }
        } catch (HttpStatusCodeException ex) {
            throw new ResponseStatusException(ex.getStatusCode(), ex.getResponseBodyAsString());
        } catch (RestClientException ex) {
            log.warn("Account verification call failed for {}: {}", accountNumber, ex.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Account service temporarily unavailable", ex);
        }
    }

    // Razorpay webhook endpoint (verifies X-Razorpay-Signature against raw request body)
    @PostMapping("/webhook")
    public ResponseEntity<String> handleWebhook(
            @RequestBody String rawPayload,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature) {
        paymentService.handleWebhook(rawPayload, signature);
        return ResponseEntity.ok("Webhook processed");
    }

    @GetMapping("/internal/summary")
    public ResponseEntity<List<Payment>> getInternalSummary() {
        return ResponseEntity.ok(paymentService.getRecentPaymentsForReconciliation());
    }

    @GetMapping("/internal/outbox")
    public ResponseEntity<Map<String, Object>> getOutboxStatus() {
        return ResponseEntity.ok(outboxService.getStatusSummary());
    }
}
