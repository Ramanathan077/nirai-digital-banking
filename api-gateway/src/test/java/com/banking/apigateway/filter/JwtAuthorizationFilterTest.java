package com.banking.apigateway.filter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtAuthorizationFilterTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private JwtAuthorizationFilter filter;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthorizationFilter();
        ReflectionTestUtils.setField(filter, "secret", SECRET);
    }

    @Test
    void allowsAuthAndWebhookEndpointsWithoutJwt() {
        for (String path : new String[]{"/api/v1/auth/login", "/api/v1/payments/webhook"}) {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.post(path).build());
            AtomicBoolean chainCalled = new AtomicBoolean(false);
            GatewayFilterChain chain = ex -> {
                chainCalled.set(true);
                return Mono.empty();
            };

            filter.filter(exchange, chain).block();
            assertTrue(chainCalled.get(), "Expected unauthenticated pass-through for: " + path);
        }
    }

    @Test
    void enforcesJwtAndAdminRoleOnBlockEndpoint() throws Exception {
        MockServerWebExchange unauth = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/accounts").build());
        filter.filter(unauth, ex -> Mono.empty()).block();
        assertEquals(HttpStatus.UNAUTHORIZED, unauth.getResponse().getStatusCode());

        String customerJwt = signJwt("alice@example.com", "CUSTOMER");
        MockServerWebExchange customerBlock = MockServerWebExchange.from(
                MockServerHttpRequest.put("/api/v1/accounts/123456789012/block")
                        .header("Authorization", "Bearer " + customerJwt)
                        .build());
        AtomicBoolean customerAllowed = new AtomicBoolean(false);
        filter.filter(customerBlock, ex -> {
            customerAllowed.set(true);
            return Mono.empty();
        }).block();
        assertFalse(customerAllowed.get());
        assertEquals(HttpStatus.FORBIDDEN, customerBlock.getResponse().getStatusCode());

        String adminJwt = signJwt("admin@example.com", "ADMIN");
        MockServerWebExchange adminBlock = MockServerWebExchange.from(
                MockServerHttpRequest.put("/api/v1/accounts/123456789012/block")
                        .header("Authorization", "Bearer " + adminJwt)
                        .build());
        AtomicBoolean adminAllowed = new AtomicBoolean(false);
        filter.filter(adminBlock, ex -> {
            adminAllowed.set(true);
            assertEquals("ADMIN", ex.getRequest().getHeaders().getFirst("X-Auth-Role"));
            assertEquals("admin@example.com", ex.getRequest().getHeaders().getFirst("X-Auth-Subject"));
            return Mono.empty();
        }).block();
        assertTrue(adminAllowed.get());
    }

    private String signJwt(String subject, String role) throws Exception {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long exp = Instant.now().plusSeconds(300).getEpochSecond();
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"sub\":\"" + subject + "\",\"role\":\"" + role + "\",\"exp\":" + exp + "}")
                        .getBytes(StandardCharsets.UTF_8));
        String unsigned = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(unsigned.getBytes(StandardCharsets.UTF_8)));
        return unsigned + "." + sig;
    }
}
