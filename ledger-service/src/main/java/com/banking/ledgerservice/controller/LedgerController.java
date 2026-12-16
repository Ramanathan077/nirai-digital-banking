package com.banking.ledgerservice.controller;

import com.banking.ledgerservice.service.LedgerService;
import com.banking.ledgerservice.service.ProofLabService;
import com.banking.ledgerservice.service.ReconciliationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/ledger")
@Slf4j
@RequiredArgsConstructor
public class LedgerController {

    private final LedgerService ledgerService;
    private final ReconciliationService reconciliationService;
    private final ProofLabService proofLabService;
    private final RestTemplate accountClient = createRestTemplate();

    @Value("${account.service.url:http://localhost:8081}")
    private String accountServiceUrl;

    private static RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);
        return new RestTemplate(factory);
    }

    @GetMapping("/trial-balance")
    public ResponseEntity<Map<String, Object>> getTrialBalance() {
        return ResponseEntity.ok(ledgerService.getTrialBalance());
    }

    @GetMapping("/entries")
    public ResponseEntity<List<Map<String, Object>>> getEntries(
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        boolean isAdmin = "ADMIN".equals(role) || (subject == null && role == null);
        List<String> owned = isAdmin ? List.of() : fetchCallerAccounts(subject, role);
        return ResponseEntity.ok(ledgerService.getLedgerEntries(owned, isAdmin));
    }

    @GetMapping("/reconciliation")
    public ResponseEntity<Map<String, Object>> getReconciliation(
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        boolean isAdmin = "ADMIN".equals(role) || (subject == null && role == null);
        List<String> owned = isAdmin ? List.of() : fetchCallerAccounts(subject, role);
        return ResponseEntity.ok(reconciliationService.reconcile(false, owned, isAdmin));
    }

    @PostMapping("/reconciliation/repair")
    public ResponseEntity<Map<String, Object>> repairReconciliation(
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        boolean isAdmin = "ADMIN".equals(role) || (subject == null && role == null);
        List<String> owned = isAdmin ? List.of() : fetchCallerAccounts(subject, role);
        return ResponseEntity.ok(reconciliationService.reconcile(true, owned, isAdmin));
    }

    @GetMapping("/outbox")
    public ResponseEntity<Map<String, Object>> getOutboxStatus() {
        return ResponseEntity.ok(reconciliationService.getAggregatedOutboxStatus());
    }

    @PostMapping("/proof-lab/double-spend")
    public ResponseEntity<Map<String, Object>> runDoubleSpend(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        String sender = str(body.get("senderAccountNumber"));
        String receiver = str(body.get("receiverAccountNumber"));
        int concurrency = parseIntOrDefault(body.get("concurrency"), 8);
        requireOwnerOrAdmin(sender, subject, role);
        return ResponseEntity.ok(proofLabService.runDoubleSpendAttack(sender, receiver, concurrency));
    }

    @PostMapping("/proof-lab/idempotency-storm")
    public ResponseEntity<Map<String, Object>> runIdempotencyStorm(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        String sender = str(body.get("senderAccountNumber"));
        String receiver = str(body.get("receiverAccountNumber"));
        int concurrency = parseIntOrDefault(body.get("concurrency"), 8);
        BigDecimal amount = body.get("amount") != null ? new BigDecimal(body.get("amount").toString()) : new BigDecimal("10.00");
        requireOwnerOrAdmin(sender, subject, role);
        return ResponseEntity.ok(proofLabService.runIdempotencyStorm(sender, receiver, amount, concurrency));
    }

    @PostMapping("/proof-lab/outbox-recovery")
    public ResponseEntity<Map<String, Object>> runOutboxRecovery() {
        return ResponseEntity.ok(proofLabService.runOutboxRecoverySimulation());
    }

    private List<String> fetchCallerAccounts(String subject, String role) {
        if (subject == null || subject.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Auth-Subject", subject);
            if (role != null) headers.set("X-Auth-Role", role);
            ResponseEntity<List<Map<String, Object>>> response = accountClient.exchange(
                    accountServiceUrl + "/api/v1/accounts",
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    new ParameterizedTypeReference<>() {});
            List<Map<String, Object>> accounts = response.getBody();
            if (accounts == null) return List.of();
            return accounts.stream()
                    .map(acc -> acc.get("accountNumber"))
                    .filter(Objects::nonNull)
                    .map(Object::toString)
                    .toList();
        } catch (HttpStatusCodeException ex) {
            throw new ResponseStatusException(ex.getStatusCode(), ex.getResponseBodyAsString());
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Account service temporarily unavailable", ex);
        }
    }

    private void requireOwnerOrAdmin(String accountNumber, String subject, String role) {
        if ((subject == null && role == null) || "ADMIN".equals(role)) {
            return;
        }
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

    private String str(Object obj) {
        return obj == null ? "" : obj.toString().trim();
    }

    private int parseIntOrDefault(Object obj, int fallback) {
        if (obj == null) return fallback;
        try {
            return Integer.parseInt(obj.toString());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
