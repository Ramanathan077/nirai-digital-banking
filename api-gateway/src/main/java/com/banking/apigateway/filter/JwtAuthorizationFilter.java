package com.banking.apigateway.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

@Component
public class JwtAuthorizationFilter implements GlobalFilter, Ordered {
    private final ObjectMapper mapper = new ObjectMapper();
    @Value("${banking.auth.jwt-secret:}") private String secret;

    @Override public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())) return chain.filter(exchange);
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        if (path.startsWith("/api/v1/auth/") || "/api/v1/payments/webhook".equals(path)) return chain.filter(exchange);
        if (!path.startsWith("/api/v1/")) return chain.filter(exchange);

        String authorization = exchange.getRequest().getHeaders().getFirst("Authorization");
        Map<?, ?> claims = validate(authorization);
        if (claims == null) return reject(exchange, HttpStatus.UNAUTHORIZED, "A valid bearer token is required");
        if (path.matches("/api/v1/accounts/[^/]+/(block|unblock)/?") && !"ADMIN".equals(claims.get("role")))
            return reject(exchange, HttpStatus.FORBIDDEN, "Administrator role required");

        String role = String.valueOf(claims.get("role"));
        String subject = String.valueOf(claims.get("sub"));
        return chain.filter(exchange.mutate().request(exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove("X-Auth-Role");
                    headers.remove("X-Auth-Subject");
                    headers.add("X-Auth-Role", role);
                    headers.add("X-Auth-Subject", subject);
                }).build()).build());
    }

    private Map<?, ?> validate(String header) {
        try {
            if (secret == null || secret.length() < 32 || header == null || !header.startsWith("Bearer ")) return null;
            String[] parts = header.substring(7).split("\\.");
            if (parts.length != 3) return null;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8)));
            if (!java.security.MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), parts[2].getBytes(StandardCharsets.US_ASCII))) return null;
            Map<?, ?> claims = mapper.readValue(Base64.getUrlDecoder().decode(parts[1]), Map.class);
            Object exp = claims.get("exp");
            if (!(exp instanceof Number) || ((Number) exp).longValue() <= System.currentTimeMillis() / 1000) return null;
            if (!(claims.get("sub") instanceof String) || !(claims.get("role") instanceof String)) return null;
            return claims;
        } catch (Exception ignored) { return null; }
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status, String message) {
        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] json = ("{\"status\":" + status.value() + ",\"error\":\"" + status.getReasonPhrase()
                + "\",\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(json);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    @Override public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }
}
