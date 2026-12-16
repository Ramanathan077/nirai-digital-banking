package com.banking.transactionservice.service;

import com.banking.transactionservice.client.AccountServiceClient;
import com.banking.transactionservice.dto.AccountSummaryDto;
import com.banking.transactionservice.dto.TransactionResponse;
import com.banking.transactionservice.dto.TransferRequest;
import com.banking.transactionservice.entity.Transaction;
import com.banking.transactionservice.entity.TransactionStatus;
import com.banking.transactionservice.entity.TransactionType;
import com.banking.transactionservice.event.TransactionCompletedEvent;
import com.banking.transactionservice.event.TransactionInitiatedEvent;
import com.banking.transactionservice.exception.AccountServiceConflictException;
import com.banking.transactionservice.exception.ExternalServiceException;
import com.banking.transactionservice.exception.InvalidTransactionException;
import com.banking.transactionservice.exception.InvalidTransactionStateException;
import com.banking.transactionservice.exception.TransactionNotFoundException;
import com.banking.transactionservice.repository.TransactionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final AccountServiceClient accountServiceClient;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final RedisTemplate<String, String> redisTemplate;
    private final TransactionTemplate transactionTemplate;
    private final OutboxService outboxService;

    @Autowired
    public TransactionService(
            TransactionRepository transactionRepository,
            AccountServiceClient accountServiceClient,
            KafkaTemplate<String, Object> kafkaTemplate,
            RedisTemplate<String, String> redisTemplate,
            TransactionTemplate transactionTemplate,
            ObjectProvider<OutboxService> outboxServiceProvider) {
        this(
                transactionRepository,
                accountServiceClient,
                kafkaTemplate,
                redisTemplate,
                transactionTemplate,
                outboxServiceProvider.getIfAvailable()
        );
    }

    TransactionService(
            TransactionRepository transactionRepository,
            AccountServiceClient accountServiceClient,
            KafkaTemplate<String, Object> kafkaTemplate,
            RedisTemplate<String, String> redisTemplate,
            TransactionTemplate transactionTemplate) {
        this(transactionRepository, accountServiceClient, kafkaTemplate, redisTemplate, transactionTemplate, (OutboxService) null);
    }

    TransactionService(
            TransactionRepository transactionRepository,
            AccountServiceClient accountServiceClient,
            KafkaTemplate<String, Object> kafkaTemplate,
            RedisTemplate<String, String> redisTemplate,
            TransactionTemplate transactionTemplate,
            OutboxService outboxService) {
        this.transactionRepository = transactionRepository;
        this.accountServiceClient = accountServiceClient;
        this.kafkaTemplate = kafkaTemplate;
        this.redisTemplate = redisTemplate;
        this.transactionTemplate = transactionTemplate;
        this.outboxService = outboxService;
    }

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private static final String TRANSACTION_INITIATED_TOPIC = "transaction.initiated";
    private static final String TRANSACTION_COMPLETED_TOPIC = "transaction.completed";
    private static final String TRANSACTION_REFUNDED_TOPIC = "transaction.refunded";
    private static final String TRANSACTION_OTP_GENERATED_TOPIC = "transaction.otp.generated";
    private static final String FRAUD_DETECTED_TOPIC = "fraud.detected";

    private static final String OTP_KEY_PREFIX = "verification:otp:";
    private static final String IDEMPOTENCY_KEY_PREFIX = "transaction:idempotency:";
    private static final String IDEMPOTENCY_REQUEST_PREFIX = "transaction:idempotency:request:";
    private static final String IDEMPOTENCY_LOCK_PREFIX = "transaction:idempotency:lock:";
    private static final long OTP_EXPIRY_MINUTES = 5L;
    private static final long KAFKA_SEND_TIMEOUT_SECONDS = 5L;

    private static final List<TransactionStatus> DAILY_LIMIT_STATUSES = List.of(
            TransactionStatus.PENDING,
            TransactionStatus.PROCESSING,
            TransactionStatus.PENDING_VERIFICATION,
            TransactionStatus.COMPLETED
    );

    public TransactionResponse transfer(TransferRequest request) {
        return transfer(request, null);
    }

    // SAGA STEP 1:
    //   1. Validate sender/receiver accounts, daily limit, and balance
    //   2. Deduct from sender via Feign Client and capture pre-debit balance
    //   3. Commit transaction as PROCESSING (refund if save fails)
    //   4. Publish transaction.initiated event synchronously (compensate if Kafka fails)
    public TransactionResponse transfer(TransferRequest request, String idempotencyKey) {
        boolean hasIdempotencyKey = idempotencyKey != null && !idempotencyKey.isBlank();
        String lockKey = hasIdempotencyKey ? IDEMPOTENCY_LOCK_PREFIX + idempotencyKey : null;

        if (hasIdempotencyKey) {
            String existingTxId = redisTemplate.opsForValue().get(IDEMPOTENCY_KEY_PREFIX + idempotencyKey);
            if (existingTxId != null) {
                String priorFingerprint = redisTemplate.opsForValue()
                        .get(IDEMPOTENCY_REQUEST_PREFIX + idempotencyKey);
                String requestedFingerprint = fingerprint(request);
                if (priorFingerprint != null && !priorFingerprint.equals(requestedFingerprint)) {
                    throw new InvalidTransactionStateException(
                            "Idempotency-Key was already used with a different transfer request");
                }
                log.info("Returning cached transaction {} for Idempotency-Key {}", existingTxId, idempotencyKey);
                return getTransaction(existingTxId);
            }
            Boolean locked = redisTemplate.opsForValue()
                    .setIfAbsent(lockKey, "IN_PROGRESS", 30, TimeUnit.SECONDS);
            if (Boolean.FALSE.equals(locked)) {
                throw new InvalidTransactionStateException(
                        "A transfer with this Idempotency-Key is already in progress");
            }
        }

        try {
            return executeTransfer(request, hasIdempotencyKey ? idempotencyKey : null);
        } finally {
            if (lockKey != null) {
                redisTemplate.delete(lockKey);
            }
        }
    }

    private TransactionResponse executeTransfer(TransferRequest request, String idempotencyKey) {
        if (request.getSenderAccountNumber().equals(request.getReceiverAccountNumber())) {
            throw new InvalidTransactionException("Sender and receiver account numbers must be different");
        }

        BigDecimal amount = normalizeAmount(request.getAmount());
        log.info("SAGA START: Transfer from {} to {} amount: {}",
                request.getSenderAccountNumber(), request.getReceiverAccountNumber(), amount);

        // Pre-validate sender & receiver accounts before mutating balances
        AccountSummaryDto sender = accountServiceClient.getAccount(request.getSenderAccountNumber());
        if (!"ACTIVE".equals(sender.getStatus())) {
            throw new AccountServiceConflictException(
                    "Sender account is not active: " + request.getSenderAccountNumber());
        }
        if (sender.getBalance().compareTo(amount) < 0) {
            throw new InvalidTransactionException(
                    "Insufficient funds for account: " + request.getSenderAccountNumber());
        }

        BigDecimal dailyUsed = transactionRepository.sumAmountBySenderSince(
                request.getSenderAccountNumber(),
                LocalDate.now().atStartOfDay(),
                DAILY_LIMIT_STATUSES);
        if (sender.getDailyTransactionLimit() != null
                && dailyUsed.add(amount).compareTo(sender.getDailyTransactionLimit()) > 0) {
            throw new InvalidTransactionException(
                    "Daily transaction limit exceeded for account: " + request.getSenderAccountNumber());
        }

        AccountSummaryDto receiver = accountServiceClient.getAccount(request.getReceiverAccountNumber());
        if (!"ACTIVE".equals(receiver.getStatus())) {
            throw new AccountServiceConflictException(
                    "Receiver account is not active: " + request.getReceiverAccountNumber());
        }

        // Step 1: Deduct balance atomically from sender and obtain exact pre-debit balance
        ResponseEntity<String> deductResponse = accountServiceClient.deductBalance(
                request.getSenderAccountNumber(), amount);
        BigDecimal preDebitBalance = parsePreviousBalance(deductResponse, sender.getBalance());

        // Step 2: Commit transaction as PROCESSING; refund sender if DB persistence fails
        Transaction savedTransaction;
        try {
            savedTransaction = transactionTemplate.execute(status -> {
                Transaction transaction = new Transaction();
                transaction.setSenderAccountNumber(request.getSenderAccountNumber());
                transaction.setReceiverAccountNumber(request.getReceiverAccountNumber());
                transaction.setAmount(amount);
                transaction.setType(TransactionType.TRANSFER);
                transaction.setStatus(TransactionStatus.PROCESSING);
                transaction.setDescription(request.getDescription());
                transaction.setReferenceNumber(UUID.randomUUID().toString());
                return transactionRepository.save(transaction);
            });
        } catch (Exception ex) {
            log.error("Failed to persist transaction after debit; compensating sender {}: {}",
                    request.getSenderAccountNumber(), ex.getMessage());
            safeRefundSender(request.getSenderAccountNumber(), amount);
            throw ex;
        }

        if (savedTransaction == null) {
            safeRefundSender(request.getSenderAccountNumber(), amount);
            throw new IllegalStateException("Transaction persistence returned null");
        }
        log.info("Transaction saved as PROCESSING: {}", savedTransaction.getId());

        // Step 3: Publish event to Kafka after transaction is committed; compensate on send failure
        TransactionInitiatedEvent event = new TransactionInitiatedEvent();
        event.setTransactionId(savedTransaction.getId());
        event.setSenderAccountNumber(savedTransaction.getSenderAccountNumber());
        event.setReceiverAccountNumber(savedTransaction.getReceiverAccountNumber());
        event.setAmount(savedTransaction.getAmount());
        event.setSenderBalance(preDebitBalance);
        event.setDescription(savedTransaction.getDescription());

        try {
            kafkaTemplate.send(TRANSACTION_INITIATED_TOPIC, savedTransaction.getId(), event)
                    .get(KAFKA_SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            log.info("SAGA STEP 2: transaction.initiated event published: {}", savedTransaction.getId());
        } catch (Exception ex) {
            log.error("Failed to publish transaction.initiated for {}; compensating sender: {}",
                    savedTransaction.getId(), ex.getMessage());
            safeRefundSender(savedTransaction.getSenderAccountNumber(), savedTransaction.getAmount());
            String txId = savedTransaction.getId();
            transactionTemplate.executeWithoutResult(status ->
                    transactionRepository.findByIdForUpdate(txId).ifPresent(tx -> {
                        tx.setStatus(TransactionStatus.FAILED);
                        tx.setFailureReason("Failed to publish fraud check event; amount refunded.");
                        tx.setCompletedAt(LocalDateTime.now());
                        transactionRepository.save(tx);
                    }));
            throw new ExternalServiceException(
                    "Unable to initiate transfer verification; sender balance has been refunded.", ex);
        }

        if (idempotencyKey != null) {
            redisTemplate.opsForValue().set(
                    IDEMPOTENCY_REQUEST_PREFIX + idempotencyKey,
                    fingerprint(request),
                    24,
                    TimeUnit.HOURS);
            redisTemplate.opsForValue().set(
                    IDEMPOTENCY_KEY_PREFIX + idempotencyKey,
                    savedTransaction.getId(),
                    24,
                    TimeUnit.HOURS);
        }

        return mapToResponse(savedTransaction);
    }

    private String fingerprint(TransferRequest request) {
        try {
            String canonical = request.getSenderAccountNumber().trim() + "\n"
                    + request.getReceiverAccountNumber().trim() + "\n"
                    + normalizeAmount(request.getAmount()).toPlainString() + "\n"
                    + (request.getDescription() == null ? "" : request.getDescription().trim());
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    @Transactional(readOnly = true)
    public TransactionResponse getTransaction(String transactionId) {
        return mapToResponse(
                transactionRepository.findById(transactionId)
                        .orElseThrow(() -> new TransactionNotFoundException(
                                "Transaction not found: " + transactionId))
        );
    }

    @Transactional(readOnly = true)
    public List<TransactionResponse> getTransactionHistory(String accountNumber) {
        return transactionRepository.findAccountHistoryOrderByCreatedAtDesc(accountNumber)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Transactional
    public void handleVerificationRequired(
            String transactionId, String accountNumber, String reason, Object amount) {
        log.info("Verification required - transaction: {} reason: {}", transactionId, reason);

        Transaction transaction = transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(() -> new TransactionNotFoundException(
                        "Transaction not found: " + transactionId));

        if (transaction.getStatus() != TransactionStatus.PROCESSING) {
            log.warn("Transaction not PROCESSING (status={}), skipping verification setup: {}",
                    transaction.getStatus(), transactionId);
            return;
        }

        String otp = String.format("%06d", 100_000 + SECURE_RANDOM.nextInt(900_000));
        String otpKey = OTP_KEY_PREFIX + transactionId;
        redisTemplate.opsForValue().set(otpKey, otp, OTP_EXPIRY_MINUTES, TimeUnit.MINUTES);

        transaction.setStatus(TransactionStatus.PENDING_VERIFICATION);
        transactionRepository.save(transaction);
        log.info("OTP generated for transaction {} - expires in {} minutes", transactionId, OTP_EXPIRY_MINUTES);

        Map<String, Object> otpEvent = new HashMap<>();
        otpEvent.put("transactionId", transactionId);
        otpEvent.put("accountNumber", accountNumber != null ? accountNumber : transaction.getSenderAccountNumber());
        otpEvent.put("reason", reason);
        otpEvent.put("otp", otp);
        otpEvent.put("amount", amount != null ? amount : transaction.getAmount());

        publishAfterCommit(TRANSACTION_OTP_GENERATED_TOPIC, transactionId, otpEvent);
    }

    @Transactional
    public TransactionResponse verifyOtp(String transactionId, String otp) {
        log.info("OTP verification for transaction: {}", transactionId);

        Transaction transaction = transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(() -> new TransactionNotFoundException(
                        "Transaction not found: " + transactionId));

        if (transaction.getStatus() != TransactionStatus.PENDING_VERIFICATION) {
            throw new InvalidTransactionStateException(
                    "Transaction is not pending verification. Current status: " + transaction.getStatus());
        }

        String otpKey = OTP_KEY_PREFIX + transactionId;
        String storedOtp = redisTemplate.opsForValue().get(otpKey);

        if (storedOtp == null) {
            log.warn("OTP expired for transaction: {}", transactionId);
            compensateTransaction(transaction, "OTP expired. Transaction cancelled and amount refunded.");
            return mapToResponse(transaction);
        }

        if (!storedOtp.equals(otp)) {
            log.warn("Wrong OTP - blocking account and refunding: {}", transactionId);
            blockAccountAndCompensate(transaction,
                    "Wrong OTP entered. Transaction cancelled and account blocked for security.");
            redisTemplate.delete(otpKey);
            return mapToResponse(transaction);
        }

        log.info("OTP verified - completing transaction: {}", transactionId);
        redisTemplate.delete(otpKey);
        completeTransaction(transaction);
        return mapToResponse(transaction);
    }

    @Transactional
    public void processCleanResult(String transactionId) {
        Transaction transaction = transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(() -> new TransactionNotFoundException(
                        "Transaction not found: " + transactionId));

        if (transaction.getStatus() != TransactionStatus.PROCESSING) {
            log.warn("Transaction not PROCESSING (status={}), skipping: {}",
                    transaction.getStatus(), transactionId);
            return;
        }

        completeTransaction(transaction);
    }

    @Transactional
    public void expirePendingVerification(String transactionId) {
        Transaction transaction = transactionRepository.findByIdForUpdate(transactionId)
                .orElse(null);
        if (transaction == null || transaction.getStatus() != TransactionStatus.PENDING_VERIFICATION) {
            return;
        }
        String otpKey = OTP_KEY_PREFIX + transactionId;
        if (Boolean.TRUE.equals(redisTemplate.hasKey(otpKey))) {
            return;
        }
        log.warn("Auto-refunding expired PENDING_VERIFICATION transaction: {}", transactionId);
        compensateTransaction(transaction, "OTP expired. Transaction cancelled and amount refunded.");
    }

    @Transactional
    public void handleCreditFailure(String transactionId, String reason) {
        Transaction transaction = transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(() -> new TransactionNotFoundException(
                        "Transaction not found: " + transactionId));

        if (transaction.getStatus() != TransactionStatus.COMPLETED) {
            log.warn("Ignoring credit failure for transaction {} in status {}",
                    transactionId, transaction.getStatus());
            return;
        }

        String failureReason = "Receiver credit failed: " + (reason != null ? reason : "Unknown error");
        accountServiceClient.creditBalance(transaction.getSenderAccountNumber(), transaction.getAmount());

        transaction.setStatus(TransactionStatus.FAILED);
        transaction.setFailureReason(failureReason);
        transaction.setCompletedAt(LocalDateTime.now());
        transactionRepository.save(transaction);

        Map<String, Object> refundEvent = new HashMap<>();
        refundEvent.put("transactionId", transaction.getId());
        refundEvent.put("senderAccountNumber", transaction.getSenderAccountNumber());
        refundEvent.put("amount", transaction.getAmount());
        refundEvent.put("reason", failureReason);
        publishAfterCommit(TRANSACTION_REFUNDED_TOPIC, transaction.getId(), refundEvent);
        log.warn("Compensated sender {} after receiver credit failure on {}",
                transaction.getSenderAccountNumber(), transactionId);
    }

    private void compensateTransaction(Transaction transaction, String reason) {
        log.warn("SAGA COMPENSATION: Refunding {} amount: {}",
                transaction.getSenderAccountNumber(), transaction.getAmount());

        // Credit money back to sender synchronously via Feign Client
        accountServiceClient.creditBalance(transaction.getSenderAccountNumber(), transaction.getAmount());

        transaction.setStatus(TransactionStatus.FLAGGED);
        transaction.setFailureReason(reason);
        transaction.setCompletedAt(LocalDateTime.now());
        transactionRepository.save(transaction);

        Map<String, Object> refundEvent = new HashMap<>();
        refundEvent.put("transactionId", transaction.getId());
        refundEvent.put("senderAccountNumber", transaction.getSenderAccountNumber());
        refundEvent.put("amount", transaction.getAmount());
        refundEvent.put("reason", reason);

        publishAfterCommit(TRANSACTION_REFUNDED_TOPIC, transaction.getId(), refundEvent);
        log.info("SAGA COMPENSATION COMPLETE: Refunded {} to {}",
                transaction.getAmount(), transaction.getSenderAccountNumber());
    }

    private void blockAccountAndCompensate(Transaction transaction, String reason) {
        // Refund sender synchronously first before publishing asynchronous block event
        compensateTransaction(transaction, reason);

        Map<String, Object> fraudEvent = new HashMap<>();
        fraudEvent.put("transactionId", transaction.getId());
        fraudEvent.put("accountNumber", transaction.getSenderAccountNumber());
        fraudEvent.put("reason", reason);

        publishAfterCommit(FRAUD_DETECTED_TOPIC, transaction.getSenderAccountNumber(), fraudEvent);
        log.warn("fraud.detected scheduled. Account will be blocked: {}", transaction.getSenderAccountNumber());
    }

    private void completeTransaction(Transaction transaction) {
        transaction.setStatus(TransactionStatus.COMPLETED);
        transaction.setCompletedAt(LocalDateTime.now());
        transactionRepository.save(transaction);

        TransactionCompletedEvent completedEvent = new TransactionCompletedEvent();
        completedEvent.setTransactionId(transaction.getId());
        completedEvent.setSenderAccountNumber(transaction.getSenderAccountNumber());
        completedEvent.setReceiverAccountNumber(transaction.getReceiverAccountNumber());
        completedEvent.setAmount(transaction.getAmount());
        completedEvent.setDescription(transaction.getDescription());

        publishAfterCommit(TRANSACTION_COMPLETED_TOPIC, transaction.getId(), completedEvent);
        log.info("SAGA COMPLETE: Transaction completed: {}", transaction.getId());
    }

    @Transactional(readOnly = true)
    public List<TransactionResponse> getRecentTransactionsForReconciliation() {
        return transactionRepository.findTop100ByOrderByCreatedAtDesc()
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    private void publishAfterCommit(String topic, String key, Object payload) {
        if (outboxService != null) {
            outboxService.enqueueAndScheduleAfterCommit(topic, key, payload);
            return;
        }
        Runnable sendTask = () -> kafkaTemplate.send(topic, key, payload)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Failed to publish Kafka event to topic={} key={}: {}",
                                topic, key, ex.getMessage(), ex);
                    }
                });

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sendTask.run();
                }
            });
        } else {
            sendTask.run();
        }
    }

    private void safeRefundSender(String senderAccountNumber, BigDecimal amount) {
        try {
            accountServiceClient.creditBalance(senderAccountNumber, amount);
        } catch (Exception refundEx) {
            log.error("CRITICAL: Failed to refund {} to {} during Saga rollback: {}",
                    amount, senderAccountNumber, refundEx.getMessage(), refundEx);
        }
    }

    private BigDecimal parsePreviousBalance(ResponseEntity<String> deductResponse, BigDecimal fallback) {
        if (deductResponse != null) {
            String headerVal = deductResponse.getHeaders().getFirst("X-Previous-Balance");
            if (headerVal != null && !headerVal.isBlank()) {
                try {
                    return new BigDecimal(headerVal);
                } catch (NumberFormatException ignored) {
                    log.warn("Invalid X-Previous-Balance header value: {}", headerVal);
                }
            }
        }
        return fallback;
    }

    private BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidTransactionException("Amount must be positive");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new InvalidTransactionException("Amount must have at most 2 decimal places");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    private TransactionResponse mapToResponse(Transaction transaction) {
        TransactionResponse response = new TransactionResponse();
        response.setId(transaction.getId());
        response.setSenderAccountNumber(transaction.getSenderAccountNumber());
        response.setReceiverAccountNumber(transaction.getReceiverAccountNumber());
        response.setAmount(transaction.getAmount());
        response.setType(transaction.getType());
        response.setStatus(transaction.getStatus());
        response.setDescription(transaction.getDescription());
        response.setFailureReason(transaction.getFailureReason());
        response.setReferenceNumber(transaction.getReferenceNumber());
        response.setCreatedAt(transaction.getCreatedAt());
        response.setCompletedAt(transaction.getCompletedAt());
        return response;
    }
}
