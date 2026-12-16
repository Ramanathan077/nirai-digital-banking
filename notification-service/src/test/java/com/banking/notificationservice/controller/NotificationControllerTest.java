package com.banking.notificationservice.controller;

import com.banking.notificationservice.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationControllerTest {

    @Test
    void listByAccountBlocksNonOwnerAndAllowsOwnerOrAdmin() {
        NotificationService service = new NotificationService();
        service.consumePaymentFailed(Map.of(
                "accountNumber", "000000000001",
                "amount", "100.00",
                "reason", "Declined"
        ));

        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.getForObject(
                "http://account-service:8081/api/v1/accounts/{accountNumber}",
                Map.class,
                "000000000001"))
                .thenReturn(Map.of("email", "alice@example.com"));

        NotificationController controller = new NotificationController(
                service, restTemplate, "http://account-service:8081");

        ResponseStatusException forbidden = assertThrows(ResponseStatusException.class,
                () -> controller.listByAccount("000000000001", "bob@example.com", "CUSTOMER"));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());

        assertEquals(1, controller.listByAccount("000000000001", "alice@example.com", "CUSTOMER").getBody().size());
        assertEquals(1, controller.listByAccount("000000000001", "admin@example.com", "ADMIN").getBody().size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void listRecentRequiresAuthAndScopesCustomerToOwnAccounts() {
        NotificationService service = new NotificationService();
        service.consumePaymentFailed(Map.of("accountNumber", "000000000001", "amount", "10.00", "reason", "Fail 1"));
        service.consumePaymentFailed(Map.of("accountNumber", "000000000002", "amount", "20.00", "reason", "Fail 2"));

        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.exchange(
                eq("http://account-service:8081/api/v1/accounts"),
                eq(HttpMethod.GET),
                any(HttpEntity.class),
                any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(List.of(Map.of("accountNumber", "000000000001"))));

        NotificationController controller = new NotificationController(
                service, restTemplate, "http://account-service:8081");

        ResponseStatusException unauth = assertThrows(ResponseStatusException.class,
                () -> controller.listRecent(null, null));
        assertEquals(HttpStatus.UNAUTHORIZED, unauth.getStatusCode());

        var aliceItems = controller.listRecent("alice@example.com", "CUSTOMER").getBody();
        assertEquals(1, aliceItems.size());
        assertEquals("000000000001", aliceItems.get(0).accountNumber());

        assertEquals(2, controller.listRecent("admin@example.com", "ADMIN").getBody().size());
    }
}
