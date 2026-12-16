package com.banking.transactionservice.config;

import com.banking.transactionservice.exception.AccountServiceConflictException;
import com.banking.transactionservice.exception.ExternalServiceException;
import com.banking.transactionservice.exception.InvalidTransactionException;
import com.banking.transactionservice.exception.ResourceNotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.Response;
import feign.codec.ErrorDecoder;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

@Component
public class FeignErrorDecoder implements ErrorDecoder {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ErrorDecoder defaultDecoder = new Default();

    @Override
    public Exception decode(String methodKey, Response response) {
        String message = extractMessage(response);
        return switch (response.status()) {
            case 400 -> new InvalidTransactionException(message);
            case 404 -> new ResourceNotFoundException(message);
            case 409 -> new AccountServiceConflictException(message);
            case 500, 502, 503, 504 -> new ExternalServiceException("Account Service error: " + message);
            default -> defaultDecoder.decode(methodKey, response);
        };
    }

    private String extractMessage(Response response) {
        if (response.body() == null) {
            return "HTTP " + response.status() + " from account-service";
        }
        try (InputStream is = response.body().asInputStream()) {
            String raw = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return "HTTP " + response.status() + " from account-service";
            }
            JsonNode node = objectMapper.readTree(raw);
            if (node.hasNonNull("message")) {
                return node.get("message").asText();
            }
            return raw;
        } catch (IOException ex) {
            return "HTTP " + response.status() + " from account-service";
        }
    }
}
