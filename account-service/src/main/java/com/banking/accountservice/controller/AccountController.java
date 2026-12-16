package com.banking.accountservice.controller;

import com.banking.accountservice.dto.AccountResponse;
import com.banking.accountservice.dto.CreateAccountRequest;
import com.banking.accountservice.service.AccountService;
import com.banking.accountservice.service.DemoSandboxService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/accounts")
@Validated
@Slf4j
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;
    private final DemoSandboxService demoSandboxService;

    @GetMapping
    public ResponseEntity<List<AccountResponse>> listAccounts(
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        if ((subject == null || subject.isBlank()) && !"ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return ResponseEntity.ok(accountService.listAccountsForCaller(subject, role));
    }

    @GetMapping("/sandbox-recipients")
    public ResponseEntity<List<Map<String, String>>> listSandboxRecipients() {
        return ResponseEntity.ok(demoSandboxService.getSandboxRecipients());
    }

    @PostMapping
    public ResponseEntity<AccountResponse> createAccount(@Valid @RequestBody CreateAccountRequest request,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject) {
        requireOwner(subject, request.getEmail());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(accountService.createAccount(request));
    }

    @GetMapping("/{accountNumber}")
    public ResponseEntity<AccountResponse> getAccount(@PathVariable String accountNumber,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        AccountResponse account = accountService.getAccount(accountNumber);
        requireOwnerOrAdmin(subject, role, account.getEmail());
        return ResponseEntity.ok(account);
    }

    @GetMapping("/{accountNumber}/balance")
    public ResponseEntity<BigDecimal> getBalance(@PathVariable String accountNumber,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        requireOwnerOrAdmin(subject, role, accountService.getAccount(accountNumber).getEmail());
        return ResponseEntity.ok(accountService.getBalance(accountNumber));
    }

    @PutMapping("/{accountNumber}/block")
    public ResponseEntity<String> blockAccount(@PathVariable String accountNumber) {
        accountService.blockAccount(accountNumber);
        return ResponseEntity.ok("Account blocked successfully");
    }

    @PutMapping("/{accountNumber}/unblock")
    public ResponseEntity<String> unblockAccount(@PathVariable String accountNumber) {
        accountService.unblockAccount(accountNumber);
        return ResponseEntity.ok("Account unblocked successfully");
    }

    // SAGA STEP 1: Deduct balance (called by Transaction Service when transfer is initiated)
    @PutMapping("/{accountNumber}/deduct")
    public ResponseEntity<String> deductBalance(
            @PathVariable String accountNumber,
            @RequestParam
            @DecimalMin(value = "0.01", message = "Amount must be positive")
            @Digits(integer = 13, fraction = 2, message = "Amount must have at most 2 decimal places")
            BigDecimal amount) {
        BigDecimal previousBalance = accountService.deductBalance(accountNumber, amount);
        return ResponseEntity.ok()
                .header("X-Previous-Balance", previousBalance.toPlainString())
                .body("Balance deducted successfully");
    }

    // SAGA STEP 4: Compensating transaction endpoint (called by Transaction Service in two scenarios:
    //   1. Fraud detected -> refund sender (undo step 1)
    //   2. Transaction completed -> credit receiver)
    @PutMapping("/{accountNumber}/credit")
    public ResponseEntity<String> creditBalance(
            @PathVariable String accountNumber,
            @RequestParam
            @DecimalMin(value = "0.01", message = "Amount must be positive")
            @Digits(integer = 13, fraction = 2, message = "Amount must have at most 2 decimal places")
            BigDecimal amount) {
        accountService.creditBalance(accountNumber, amount);
        return ResponseEntity.ok("Balance credited successfully");
    }

    private void requireOwner(String subject, String ownerEmail) {
        requireOwnerOrAdmin(subject, null, ownerEmail);
    }

    private void requireOwnerOrAdmin(String subject, String role, String ownerEmail) {
        // Internal service-to-service calls bypass the public gateway and carry no end-user identity.
        if (subject == null && role == null) return;
        if ("ADMIN".equals(role)) return;
        if (subject == null || ownerEmail == null || !subject.equalsIgnoreCase(ownerEmail))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account is not associated with the signed-in user");
    }
}
