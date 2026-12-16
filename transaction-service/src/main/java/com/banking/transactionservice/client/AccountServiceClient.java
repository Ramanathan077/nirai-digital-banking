package com.banking.transactionservice.client;

import com.banking.transactionservice.dto.AccountSummaryDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;

@FeignClient(name = "account-service", url = "${account.service.url}")
public interface AccountServiceClient {

    @GetMapping("/api/v1/accounts/{accountNumber}")
    AccountSummaryDto getAccount(@PathVariable String accountNumber);

    @PutMapping("/api/v1/accounts/{accountNumber}/deduct")
    ResponseEntity<String> deductBalance(@PathVariable String accountNumber, @RequestParam BigDecimal amount);

    @PutMapping("/api/v1/accounts/{accountNumber}/credit")
    String creditBalance(@PathVariable String accountNumber, @RequestParam BigDecimal amount);
}
