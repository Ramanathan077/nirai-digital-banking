package com.banking.transactionservice.controller;

import com.banking.transactionservice.dto.TransactionResponse;
import com.banking.transactionservice.dto.TransferRequest;
import com.banking.transactionservice.service.OutboxService;
import com.banking.transactionservice.service.TransactionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/transactions")
@Validated
@Slf4j
@RequiredArgsConstructor
public class TransactionController {

    private final TransactionService transactionService;
    private final OutboxService outboxService;
    private final com.banking.transactionservice.client.AccountServiceClient accountServiceClient;

    @PostMapping("/transfer")
    public ResponseEntity<TransactionResponse> transfer(
            @Valid @RequestBody TransferRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        requireOwnerOrAdmin(subject, role, request.getSenderAccountNumber());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(transactionService.transfer(request, idempotencyKey));
    }

    @GetMapping("/{transactionId}")
    public ResponseEntity<TransactionResponse> getTransaction(@PathVariable String transactionId,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        TransactionResponse tx = transactionService.getTransaction(transactionId);
        if (!(subject == null && role == null) && !"ADMIN".equals(role)
                && !isOwner(subject, tx.getSenderAccountNumber()) && !isOwner(subject, tx.getReceiverAccountNumber()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Transaction is not associated with the signed-in user");
        return ResponseEntity.ok(tx);
    }

    @GetMapping("/account/{accountNumber}")
    public ResponseEntity<List<TransactionResponse>> getTransactionHistory(@PathVariable String accountNumber,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        requireOwnerOrAdmin(subject, role, accountNumber);
        return ResponseEntity.ok(transactionService.getTransactionHistory(accountNumber));
    }

    @PostMapping("/{transactionId}/verify")
    public ResponseEntity<TransactionResponse> verifyOtp(
            @PathVariable String transactionId,
            @RequestParam @NotBlank(message = "OTP is required") String otp,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        TransactionResponse tx = transactionService.getTransaction(transactionId);
        requireOwnerOrAdmin(subject, role, tx.getSenderAccountNumber());
        log.info("OTP verification request - transaction: {}", transactionId);
        return ResponseEntity.ok(transactionService.verifyOtp(transactionId, otp));
    }

    @GetMapping("/internal/summary")
    public ResponseEntity<List<TransactionResponse>> getInternalSummary() {
        return ResponseEntity.ok(transactionService.getRecentTransactionsForReconciliation());
    }

    @GetMapping("/internal/outbox")
    public ResponseEntity<Map<String, Object>> getOutboxStatus() {
        return ResponseEntity.ok(outboxService.getStatusSummary());
    }

    @GetMapping("/internal/outbox/{id}")
    public ResponseEntity<Map<String, Object>> getOutboxEvent(@PathVariable String id) {
        return ResponseEntity.ok(outboxService.getEventById(id));
    }

    @PostMapping("/internal/outbox/simulate-retry")
    public ResponseEntity<Map<String, Object>> simulateOutboxRetry() {
        return ResponseEntity.ok(outboxService.createSimulatedRetryProbe());
    }

    private void requireOwnerOrAdmin(String subject, String role, String accountNumber) {
        if (subject == null && role == null) return;
        if ("ADMIN".equals(role)) return;
        if (!isOwner(subject, accountNumber))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account is not associated with the signed-in user");
    }
    private boolean isOwner(String subject, String accountNumber) {
        return subject != null && subject.equalsIgnoreCase(accountServiceClient.getAccount(accountNumber).getEmail());
    }
}
