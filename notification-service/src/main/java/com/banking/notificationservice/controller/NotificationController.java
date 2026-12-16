package com.banking.notificationservice.controller;

import com.banking.notificationservice.model.NotificationItem;
import com.banking.notificationservice.service.NotificationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/notifications")
@Slf4j
public class NotificationController {

    private final NotificationService notificationService;
    private final RestTemplate accountClient;
    private final String accountServiceUrl;

    @Autowired
    public NotificationController(
            NotificationService notificationService,
            @Value("${account.service.url:http://localhost:8081}") String accountServiceUrl) {
        this(notificationService, createRestTemplate(), accountServiceUrl);
    }

    NotificationController(
            NotificationService notificationService,
            RestTemplate accountClient,
            String accountServiceUrl) {
        this.notificationService = notificationService;
        this.accountClient = accountClient;
        this.accountServiceUrl = accountServiceUrl;
    }

    private static RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);
        return new RestTemplate(factory);
    }

    @GetMapping
    public ResponseEntity<List<NotificationItem>> listRecent(
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        if ("ADMIN".equals(role)) {
            return ResponseEntity.ok(notificationService.getRecentNotifications(null));
        }
        if (subject == null || subject.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        List<String> ownedAccountNumbers = fetchCallerAccountNumbers(subject, role);
        return ResponseEntity.ok(notificationService.getRecentNotificationsForAccounts(ownedAccountNumbers));
    }

    @GetMapping("/account/{accountNumber}")
    public ResponseEntity<List<NotificationItem>> listByAccount(
            @PathVariable String accountNumber,
            @RequestHeader(value = "X-Auth-Subject", required = false) String subject,
            @RequestHeader(value = "X-Auth-Role", required = false) String role) {
        requireOwnerOrAdmin(accountNumber, subject, role);
        return ResponseEntity.ok(notificationService.getRecentNotifications(accountNumber));
    }

    private List<String> fetchCallerAccountNumbers(String subject, String role) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Auth-Subject", subject);
            if (role != null) {
                headers.set("X-Auth-Role", role);
            }
            ResponseEntity<List<Map<String, Object>>> response = accountClient.exchange(
                    accountServiceUrl + "/api/v1/accounts",
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    new ParameterizedTypeReference<>() {}
            );
            List<Map<String, Object>> accounts = response.getBody();
            if (accounts == null) {
                return List.of();
            }
            return accounts.stream()
                    .map(acc -> acc.get("accountNumber"))
                    .filter(Objects::nonNull)
                    .map(Object::toString)
                    .toList();
        } catch (HttpStatusCodeException ex) {
            throw new ResponseStatusException(ex.getStatusCode(), ex.getResponseBodyAsString());
        } catch (RestClientException ex) {
            log.warn("Account list lookup failed for {}: {}", subject, ex.getMessage());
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
}
