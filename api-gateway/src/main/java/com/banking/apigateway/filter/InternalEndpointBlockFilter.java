package com.banking.apigateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Blocks internal Account Service Saga and administrative endpoints from external callers
 * traversing the public API Gateway.
 */
@Component
public class InternalEndpointBlockFilter implements GlobalFilter, Ordered {

    private static final Set<String> RESTRICTED_ACCOUNT_OPERATIONS = Set.of("deduct", "credit");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        List<String> segments = exchange.getRequest()
                .getPath()
                .pathWithinApplication()
                .elements()
                .stream()
                .filter(PathContainer.PathSegment.class::isInstance)
                .map(PathContainer.PathSegment.class::cast)
                .map(segment -> segment.valueToMatch().toLowerCase(Locale.ROOT))
                .filter(segment -> !segment.isEmpty())
                .toList();

        if (isRestrictedEndpoint(segments)) {
            byte[] body = ("{\"status\":403,\"error\":\"Forbidden\","
                    + "\"message\":\"Internal service endpoint is not accessible via API Gateway\"}")
                    .getBytes(StandardCharsets.UTF_8);

            exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body);
            return exchange.getResponse().writeWith(Mono.just(buffer));
        }

        return chain.filter(exchange);
    }

    private boolean isRestrictedEndpoint(List<String> segments) {
        if (segments.size() < 4 || !"api".equals(segments.get(0)) || !"v1".equals(segments.get(1))) {
            return false;
        }
        if (segments.subList(2, segments.size()).contains("internal")) {
            return true;
        }
        if (segments.size() < 5 || !"accounts".equals(segments.get(2))) {
            return false;
        }
        String lastSegment = segments.get(segments.size() - 1);
        return RESTRICTED_ACCOUNT_OPERATIONS.contains(lastSegment);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }
}
