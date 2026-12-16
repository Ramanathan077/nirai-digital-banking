package com.banking.ledgerservice.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class ProofLabService {

    private final LedgerService ledgerService;
    private final RestTemplate restTemplate;
    private final String accountServiceUrl;
    private final String transactionServiceUrl;
    private final ExecutorService labPool;

    @Autowired
    public ProofLabService(
            LedgerService ledgerService,
            @Value("${account.service.url:http://localhost:8081}") String accountServiceUrl,
            @Value("${transaction.service.url:http://localhost:8082}") String transactionServiceUrl) {
        this(ledgerService, createRestTemplate(), accountServiceUrl, transactionServiceUrl);
    }

    ProofLabService(
            LedgerService ledgerService,
            RestTemplate restTemplate,
            String accountServiceUrl,
            String transactionServiceUrl) {
        this.ledgerService = ledgerService;
        this.restTemplate = restTemplate;
        this.accountServiceUrl = accountServiceUrl;
        this.transactionServiceUrl = transactionServiceUrl;
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                4, 10, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(32),
                r -> {
                    Thread t = new Thread(r, "ledger-proof-lab");
                    t.setDaemon(true);
                    return t;
                });
        pool.allowCoreThreadTimeOut(true);
        this.labPool = pool;
    }

    @PreDestroy
    public void shutdown() {
        labPool.shutdownNow();
    }

    private static RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(20000);
        return new RestTemplate(factory);
    }

    public Map<String, Object> runDoubleSpendAttack(
            String senderAccountNumber,
            String receiverAccountNumber,
            int requestedConcurrency) {
        int concurrency = Math.max(2, Math.min(10, requestedConcurrency));
        validateTransferPair(senderAccountNumber, receiverAccountNumber);

        Map<String, Object> sender = fetchAccount(senderAccountNumber);
        if (!"ACTIVE".equals(String.valueOf(sender.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sender account must be ACTIVE for Proof Lab");
        }
        BigDecimal balanceBefore = new BigDecimal(String.valueOf(sender.get("balance")));
        if (balanceBefore.compareTo(new BigDecimal("50.00")) < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Sender balance must be at least 50.00 to run double-spend race test");
        }

        BigDecimal dailyLimit = sender.get("dailyTransactionLimit") != null
                ? new BigDecimal(String.valueOf(sender.get("dailyTransactionLimit")))
                : balanceBefore;
        BigDecimal attackAmount = balanceBefore.min(dailyLimit)
                .multiply(new BigDecimal("0.70"))
                .setScale(2, RoundingMode.HALF_UP);
        if (attackAmount.compareTo(BigDecimal.ONE) < 0) {
            attackAmount = BigDecimal.ONE.setScale(2, RoundingMode.UNNECESSARY);
        }

        List<Map<String, Object>> attempts = fireConcurrentTransfers(
                senderAccountNumber,
                receiverAccountNumber,
                attackAmount,
                concurrency,
                false,
                "ProofLab Double-Spend Race");

        sleepQuietly(350);
        BigDecimal balanceAfter = new BigDecimal(String.valueOf(fetchAccount(senderAccountNumber).get("balance")));

        int accepted = 0;
        int rejected = 0;
        for (Map<String, Object> attempt : attempts) {
            if (Boolean.TRUE.equals(attempt.get("accepted"))) {
                accepted++;
            } else {
                rejected++;
            }
        }

        BigDecimal actualDebited = balanceBefore.subtract(balanceAfter);
        BigDecimal expectedDebited = attackAmount.multiply(BigDecimal.valueOf(accepted));
        BigDecimal drift = actualDebited.subtract(expectedDebited).abs();

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("experiment", "DOUBLE_SPEND_RACE");
        report.put("concurrency", concurrency);
        report.put("attackAmountPerRequest", attackAmount);
        report.put("balanceBefore", balanceBefore);
        report.put("balanceAfter", balanceAfter);
        report.put("acceptedCount", accepted);
        report.put("rejectedCount", rejected);
        report.put("actualDebited", actualDebited);
        report.put("expectedDebited", expectedDebited);
        report.put("drift", drift);
        report.put("passed", accepted <= 1 && balanceAfter.compareTo(BigDecimal.ZERO) >= 0 && drift.compareTo(BigDecimal.ZERO) == 0);
        report.put("trialBalance", ledgerService.getTrialBalance());
        report.put("attempts", attempts);
        return report;
    }

    public Map<String, Object> runIdempotencyStorm(
            String senderAccountNumber,
            String receiverAccountNumber,
            BigDecimal requestedAmount,
            int requestedConcurrency) {
        int concurrency = Math.max(2, Math.min(10, requestedConcurrency));
        validateTransferPair(senderAccountNumber, receiverAccountNumber);

        Map<String, Object> sender = fetchAccount(senderAccountNumber);
        if (!"ACTIVE".equals(String.valueOf(sender.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sender account must be ACTIVE for Proof Lab");
        }
        BigDecimal balanceBefore = new BigDecimal(String.valueOf(sender.get("balance")));
        if (balanceBefore.compareTo(new BigDecimal("10.00")) < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Sender balance must be at least 10.00 to run idempotency storm");
        }

        BigDecimal amount = requestedAmount != null && requestedAmount.compareTo(BigDecimal.ZERO) > 0
                ? requestedAmount.setScale(2, RoundingMode.HALF_UP)
                : new BigDecimal("10.00");
        BigDecimal maxSafe = balanceBefore.multiply(new BigDecimal("0.25")).setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(maxSafe) > 0) {
            amount = maxSafe.max(BigDecimal.ONE.setScale(2, RoundingMode.UNNECESSARY));
        }

        List<Map<String, Object>> attempts = fireConcurrentTransfers(
                senderAccountNumber,
                receiverAccountNumber,
                amount,
                concurrency,
                true,
                "ProofLab Idempotency Storm");

        sleepQuietly(350);
        BigDecimal balanceAfter = new BigDecimal(String.valueOf(fetchAccount(senderAccountNumber).get("balance")));

        Set<String> uniqueTxIds = new HashSet<>();
        for (Map<String, Object> attempt : attempts) {
            Object txId = attempt.get("transactionId");
            if (txId != null && !txId.toString().isBlank()) {
                uniqueTxIds.add(txId.toString());
            }
        }

        BigDecimal actualDebited = balanceBefore.subtract(balanceAfter);
        BigDecimal expectedDebited = uniqueTxIds.isEmpty() ? BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY) : amount;
        BigDecimal drift = actualDebited.subtract(expectedDebited).abs();

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("experiment", "IDEMPOTENCY_STORM");
        report.put("concurrency", concurrency);
        report.put("stormAmount", amount);
        report.put("balanceBefore", balanceBefore);
        report.put("balanceAfter", balanceAfter);
        report.put("uniqueTransactionIds", uniqueTxIds);
        report.put("uniqueTransactionCount", uniqueTxIds.size());
        report.put("actualDebited", actualDebited);
        report.put("expectedDebited", expectedDebited);
        report.put("drift", drift);
        report.put("passed", uniqueTxIds.size() == 1 && drift.compareTo(BigDecimal.ZERO) == 0);
        report.put("trialBalance", ledgerService.getTrialBalance());
        report.put("attempts", attempts);
        return report;
    }

    public Map<String, Object> runOutboxRecoverySimulation() {
        ResponseEntity<Map<String, Object>> initialResp = restTemplate.exchange(
                transactionServiceUrl + "/api/v1/transactions/internal/outbox/simulate-retry",
                HttpMethod.POST,
                null,
                new ParameterizedTypeReference<>() {});
        Map<String, Object> initial = initialResp.getBody() != null ? initialResp.getBody() : Map.of();
        String eventId = String.valueOf(initial.get("id"));

        Map<String, Object> finalState = initial;
        for (int i = 0; i < 16; i++) {
            sleepQuietly(400);
            ResponseEntity<Map<String, Object>> check = restTemplate.exchange(
                    transactionServiceUrl + "/api/v1/transactions/internal/outbox/" + eventId,
                    HttpMethod.GET,
                    null,
                    new ParameterizedTypeReference<>() {});
            if (check.getBody() != null) {
                finalState = check.getBody();
                if ("SENT".equals(String.valueOf(finalState.get("status")))) {
                    break;
                }
            }
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("experiment", "OUTBOX_DURABLE_RECOVERY");
        report.put("initialEvent", initial);
        report.put("finalEvent", finalState);
        report.put("recovered", "SENT".equals(String.valueOf(finalState.get("status"))));
        report.put("trialBalance", ledgerService.getTrialBalance());
        return report;
    }

    private List<Map<String, Object>> fireConcurrentTransfers(
            String sender,
            String receiver,
            BigDecimal amount,
            int concurrency,
            boolean sharedIdempotencyKey,
            String description) {
        String sharedKey = sharedIdempotencyKey ? "proof-storm-" + UUID.randomUUID() : null;
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Map<String, Object>>> futures = new ArrayList<>(concurrency);

        try {
            List<Callable<Map<String, Object>>> tasks = new ArrayList<>(concurrency);
            for (int i = 1; i <= concurrency; i++) {
                final int index = i;
                final String idemKey = sharedIdempotencyKey ? sharedKey : "proof-race-" + index + "-" + UUID.randomUUID();
                tasks.add(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    long t0 = System.nanoTime();
                    Map<String, Object> res = new LinkedHashMap<>();
                    res.put("thread", index);
                    res.put("idempotencyKey", idemKey);
                    try {
                        HttpHeaders headers = new HttpHeaders();
                        headers.setContentType(MediaType.APPLICATION_JSON);
                        headers.set("Idempotency-Key", idemKey);
                        Map<String, Object> body = Map.of(
                                "senderAccountNumber", sender,
                                "receiverAccountNumber", receiver,
                                "amount", amount,
                                "description", description + " #" + index
                        );
                        ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                                transactionServiceUrl + "/api/v1/transactions/transfer",
                                HttpMethod.POST,
                                new HttpEntity<>(body, headers),
                                new ParameterizedTypeReference<>() {});
                        Map<String, Object> respBody = response.getBody();
                        res.put("httpStatus", response.getStatusCode().value());
                        res.put("accepted", true);
                        res.put("transactionId", respBody != null ? respBody.get("id") : null);
                        res.put("txStatus", respBody != null ? respBody.get("status") : null);
                    } catch (HttpStatusCodeException ex) {
                        res.put("httpStatus", ex.getStatusCode().value());
                        res.put("accepted", false);
                        res.put("error", ex.getResponseBodyAsString());
                    } catch (RestClientException ex) {
                        res.put("httpStatus", 503);
                        res.put("accepted", false);
                        res.put("error", ex.getMessage());
                    }
                    res.put("latencyMs", (System.nanoTime() - t0) / 1_000_000L);
                    return res;
                });
            }

            for (Callable<Map<String, Object>> task : tasks) {
                futures.add(labPool.submit(task));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            List<Map<String, Object>> results = new ArrayList<>(concurrency);
            for (Future<Map<String, Object>> future : futures) {
                results.add(future.get(25, TimeUnit.SECONDS));
            }
            return results;
        } catch (Exception ex) {
            for (Future<Map<String, Object>> future : futures) {
                future.cancel(true);
            }
            throw new IllegalStateException("Proof Lab concurrent execution failed: " + ex.getMessage(), ex);
        }
    }

    private void validateTransferPair(String sender, String receiver) {
        if (sender == null || sender.isBlank() || receiver == null || receiver.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sender and receiver account numbers are required");
        }
        if (sender.trim().equals(receiver.trim())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sender and receiver accounts must differ");
        }
    }

    private Map<String, Object> fetchAccount(String accountNumber) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> account = restTemplate.getForObject(
                    accountServiceUrl + "/api/v1/accounts/{accountNumber}", Map.class, accountNumber);
            if (account == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found: " + accountNumber);
            }
            return account;
        } catch (HttpStatusCodeException ex) {
            throw new ResponseStatusException(ex.getStatusCode(), ex.getResponseBodyAsString());
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Account service unavailable", ex);
        }
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
