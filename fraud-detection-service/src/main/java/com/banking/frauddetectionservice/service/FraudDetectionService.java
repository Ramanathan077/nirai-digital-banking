package com.banking.frauddetectionservice.service;

import com.banking.frauddetectionservice.client.AccountServiceClient;
import com.banking.frauddetectionservice.model.FraudCheckResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
@RequiredArgsConstructor
public class FraudDetectionService {

    private final AccountServiceClient accountServiceClient;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final RedisTemplate<String, String> redisTemplate;

    @Value("${fraud.max-transactions-per-minute}")
    private int maxTransactionsPerMinute;

    @Value("${fraud.suspicious-amount-multiplier}")
    private double suspiciousAmountMultiplier;

    @Value("${fraud.max-balance-percentage}")
    private double maxBalancePercentage;

    private static final String VERIFICATION_REQUIRED_TOPIC = "verification.required";
    private static final String FRAUD_CHECK_CLEAN_RESULT_TOPIC = "fraud.check.clean";
    private static final long VELOCITY_WINDOW_SECONDS = 60L;
    private static final long KAFKA_SEND_TIMEOUT_SECONDS = 5L;

    private static final DefaultRedisScript<Long> VELOCITY_INCR_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('INCR', KEYS[1]) "
                    + "if current == 1 or redis.call('TTL', KEYS[1]) == -1 then "
                    + "  redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) "
                    + "end "
                    + "return current",
            Long.class);

    private static final DefaultRedisScript<String> UPDATE_AVERAGE_SCRIPT = new DefaultRedisScript<>(
            "local avgStr = redis.call('GET', KEYS[1]) "
                    + "local amt = tonumber(ARGV[1]) "
                    + "if not amt then return nil end "
                    + "local avg = tonumber(avgStr) "
                    + "local newAvg = avg and ((avg + amt) / 2.0) or amt "
                    + "local formatted = string.format('%.2f', newAvg) "
                    + "redis.call('SET', KEYS[1], formatted) "
                    + "return formatted",
            String.class);

    public void checkTransaction(Map<String, Object> payload) {
        String transactionId = extractString(payload, "transactionId");
        String accountNumber = extractString(payload, "senderAccountNumber");
        Object amountObj = payload.get("amount");
        if (transactionId == null || accountNumber == null || amountObj == null) {
            throw new IllegalArgumentException("Invalid transaction.initiated payload: " + payload);
        }

        BigDecimal amount;
        try {
            amount = new BigDecimal(amountObj.toString());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid amount in transaction.initiated payload: " + amountObj, ex);
        }

        BigDecimal preTransactionBalance = resolvePreTransactionBalance(payload, accountNumber, amount);
        log.info("Checking transaction: {} | account: {} | amount: {} | pre-tx balance: {}",
                transactionId, accountNumber, amount, preTransactionBalance);

        FraudCheckResult result = performFraudCheck(accountNumber, amount, preTransactionBalance);

        if (result.isFraud()) {
            log.info("Suspicious activity detected in account: {} | reason: {}. Requesting OTP verification.",
                    accountNumber, result.getReason());

            Map<String, Object> verificationEvent = new HashMap<>();
            verificationEvent.put("transactionId", transactionId);
            verificationEvent.put("accountNumber", accountNumber);
            verificationEvent.put("amount", amount);
            verificationEvent.put("reason", result.getReason());

            sendKafkaSync(VERIFICATION_REQUIRED_TOPIC, transactionId, verificationEvent);
        } else {
            log.info("Transaction clean: {}", transactionId);

            Map<String, Object> cleanEvent = new HashMap<>();
            cleanEvent.put("transactionId", transactionId);
            cleanEvent.put("isFraud", false);
            cleanEvent.put("reason", null);

            sendKafkaSync(FRAUD_CHECK_CLEAN_RESULT_TOPIC, transactionId, cleanEvent);
        }
    }

    private BigDecimal resolvePreTransactionBalance(
            Map<String, Object> payload, String accountNumber, BigDecimal amount) {
        Object senderBalanceObj = payload.get("senderBalance");
        if (senderBalanceObj != null) {
            try {
                return new BigDecimal(senderBalanceObj.toString());
            } catch (NumberFormatException ex) {
                log.warn("Invalid senderBalance '{}' in payload; falling back to Account Service", senderBalanceObj);
            }
        }
        BigDecimal postDebitBalance = accountServiceClient.getBalance(accountNumber);
        return postDebitBalance != null ? postDebitBalance.add(amount) : BigDecimal.ZERO;
    }

    private FraudCheckResult performFraudCheck(
            String accountNumber, BigDecimal amount, BigDecimal preTransactionBalance) {
        // Pattern 1: Velocity check (atomic INCR + EXPIRE)
        if (isVelocityExceeded(accountNumber)) {
            return new FraudCheckResult(true, "Too many transactions in 60 seconds (velocity limit exceeded)");
        }

        // Pattern 2: Unusual amount vs running average (read-only until all checks pass)
        if (isAmountSuspicious(accountNumber, amount)) {
            return new FraudCheckResult(true,
                    "Unusual transaction amount (exceeds " + suspiciousAmountMultiplier + "x your average)");
        }

        // Pattern 3: Balance percentage check against pre-debit balance (90% of balance)
        if (preTransactionBalance.compareTo(BigDecimal.ZERO) > 0
                && isBalanceCheckFailed(preTransactionBalance, amount)) {
            return new FraudCheckResult(true, "Transaction exceeds 90% of account balance");
        }

        // Only update running average for clean transactions so fraud attempts cannot poison baseline
        updateRunningAverage(accountNumber, amount);
        return new FraudCheckResult(false, null);
    }

    private boolean isVelocityExceeded(String accountNumber) {
        String key = "fraud:velocity:" + accountNumber;
        Long count = redisTemplate.execute(
                VELOCITY_INCR_SCRIPT,
                Collections.singletonList(key),
                String.valueOf(VELOCITY_WINDOW_SECONDS));

        log.info("Velocity check - account: {} | count: {}", accountNumber, count);
        return count != null && count > maxTransactionsPerMinute;
    }

    private boolean isAmountSuspicious(String accountNumber, BigDecimal amount) {
        String averageKey = "fraud:average_amount:" + accountNumber;
        String averageStr = redisTemplate.opsForValue().get(averageKey);

        if (averageStr == null) {
            return false;
        }

        BigDecimal averageAmount = new BigDecimal(averageStr);
        BigDecimal threshold = averageAmount.multiply(BigDecimal.valueOf(suspiciousAmountMultiplier));
        boolean suspicious = amount.compareTo(threshold) > 0;
        log.info("Amount check - amount: {} | threshold: {} | suspicious: {}", amount, threshold, suspicious);
        return suspicious;
    }

    private void updateRunningAverage(String accountNumber, BigDecimal amount) {
        String averageKey = "fraud:average_amount:" + accountNumber;
        redisTemplate.execute(
                UPDATE_AVERAGE_SCRIPT,
                Collections.singletonList(averageKey),
                amount.toPlainString());
    }

    private boolean isBalanceCheckFailed(BigDecimal preTransactionBalance, BigDecimal amount) {
        BigDecimal maxAllowed = preTransactionBalance.multiply(BigDecimal.valueOf(maxBalancePercentage));
        boolean suspicious = amount.compareTo(maxAllowed) > 0;
        log.info("Balance check - amount: {} | maxAllowed: {} | suspicious: {}", amount, maxAllowed, suspicious);
        return suspicious;
    }

    private void sendKafkaSync(String topic, String key, Object payload) {
        try {
            kafkaTemplate.send(topic, key, payload).get(KAFKA_SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish event to topic " + topic + " for key " + key, ex);
        }
    }

    private String extractString(Map<String, Object> payload, String key) {
        Object val = payload.get(key);
        if (val == null) {
            return null;
        }
        String str = val.toString();
        return str.isBlank() ? null : str;
    }
}
