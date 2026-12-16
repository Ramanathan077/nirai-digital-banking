package com.banking.apigateway.filter;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InternalEndpointBlockFilterTest {

    private final InternalEndpointBlockFilter filter = new InternalEndpointBlockFilter();

    @Test
    void blocksInternalDeductAndCreditEndpoints() {
        String[] blockedPaths = {
                "/api/v1/accounts/123456789012/deduct?amount=100",
                "/api/v1/accounts/123456789012/credit?amount=100",
                "/api/v1/accounts/123456789012/DEDUCT/",
                "/api/v1/accounts/123456789012/credit;matrix=1",
                "/api/v1/transactions/internal/summary",
                "/api/v1/transactions/internal/outbox",
                "/api/v1/payments/internal/summary"
        };

        for (String path : blockedPaths) {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.put(path).build());
            AtomicBoolean chainCalled = new AtomicBoolean(false);
            GatewayFilterChain chain = ex -> {
                chainCalled.set(true);
                return Mono.empty();
            };

            filter.filter(exchange, chain).block();

            assertFalse(chainCalled.get(), "Expected gateway chain not to be called for: " + path);
            assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        }
    }

    @Test
    void allowsPublicAndAdminRoutedAccountEndpoints() {
        String[] allowedPaths = {
                "/api/v1/accounts",
                "/api/v1/accounts/123456789012",
                "/api/v1/accounts/123456789012/balance",
                "/api/v1/accounts/123456789012/block"
        };

        for (String path : allowedPaths) {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.get(path).build());
            AtomicBoolean chainCalled = new AtomicBoolean(false);
            GatewayFilterChain chain = ex -> {
                chainCalled.set(true);
                return Mono.empty();
            };

            filter.filter(exchange, chain).block();

            assertTrue(chainCalled.get(), "Expected gateway chain to be called for: " + path);
        }
    }
}
