package com.banking.paymentservice.service;

import com.banking.paymentservice.dto.CreatePaymentRequest;
import com.banking.paymentservice.dto.PaymentOrderResponse;
import com.banking.paymentservice.dto.VerifyPaymentRequest;
import com.banking.paymentservice.entity.Payment;
import com.banking.paymentservice.entity.PaymentStatus;
import com.banking.paymentservice.exception.InvalidPaymentAmountException;
import com.banking.paymentservice.exception.InvalidWebhookPayloadException;
import com.banking.paymentservice.exception.InvalidWebhookSignatureException;
import com.banking.paymentservice.exception.PaymentNotFoundException;
import com.banking.paymentservice.repository.PaymentRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONObject;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Slf4j
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final RazorpayClient razorpayClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final OutboxService outboxService;

    @Value("${razorpay.key-id:}")
    private String keyId;

    @Value("${razorpay.key-secret:}")
    private String keySecret;

    @Value("${razorpay.webhook-secret:}")
    private String webhookSecret;

    @Value("${razorpay.enabled:false}")
    private boolean razorpayEnabled;

    private static final String PAYMENT_COMPLETED_TOPIC = "payment.completed";
    private static final String PAYMENT_FAILED_TOPIC = "payment.failed";

    @Autowired
    public PaymentService(
            PaymentRepository paymentRepository,
            KafkaTemplate<String, Object> kafkaTemplate,
            ObjectProvider<RazorpayClient> razorpayClientProvider,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            ObjectProvider<OutboxService> outboxServiceProvider) {
        this(
                paymentRepository,
                kafkaTemplate,
                razorpayClientProvider.getIfAvailable(),
                objectMapper,
                transactionTemplate,
                outboxServiceProvider.getIfAvailable()
        );
    }

    PaymentService(
            PaymentRepository paymentRepository,
            KafkaTemplate<String, Object> kafkaTemplate,
            RazorpayClient razorpayClient,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate) {
        this(paymentRepository, kafkaTemplate, razorpayClient, objectMapper, transactionTemplate, (OutboxService) null);
    }

    PaymentService(
            PaymentRepository paymentRepository,
            KafkaTemplate<String, Object> kafkaTemplate,
            RazorpayClient razorpayClient,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            OutboxService outboxService) {
        this.paymentRepository = paymentRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.razorpayClient = razorpayClient;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.outboxService = outboxService;
    }

    @Transactional(readOnly = true)
    public List<Payment> getPaymentsForAccount(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new IllegalArgumentException("Account number is required");
        }
        return paymentRepository.findByAccountNumberOrderByCreatedAtDesc(accountNumber.trim());
    }

    @Transactional(readOnly = true)
    public Payment getPaymentById(String paymentId) {
        return paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found: " + paymentId));
    }

    @Transactional(readOnly = true)
    public Payment getPaymentByOrderId(String razorpayOrderId) {
        return paymentRepository.findByRazorpayOrderId(razorpayOrderId)
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found for order: " + razorpayOrderId));
    }

    public PaymentOrderResponse createPaymentOrder(CreatePaymentRequest request) throws RazorpayException {
        BigDecimal normalizedAmount = normalizeAmount(request.getAmount());
        log.info("Creating payment order for account: {} amount: {}",
                request.getAccountNumber(), normalizedAmount);
        String razorpayOrderId;
        if (razorpayEnabled) {
            if (razorpayClient == null) {
                throw new IllegalStateException("Razorpay client is not configured");
            }
            long convertedAmount = normalizedAmount.multiply(BigDecimal.valueOf(100)).longValueExact();
            JSONObject orderRequest = new JSONObject();
            orderRequest.put("amount", convertedAmount);
            orderRequest.put("currency", "INR");
            String receiptId = System.currentTimeMillis()
                    + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
            orderRequest.put("receipt", receiptId);
            Order razorpayOrder = razorpayClient.orders.create(orderRequest);
            razorpayOrderId = razorpayOrder.get("id").toString();
            log.info("Razorpay order created: {}", razorpayOrderId);
        } else {
            razorpayOrderId = "demo_order_" + UUID.randomUUID().toString().replace("-", "");
            log.info("Created local demo payment order: {}", razorpayOrderId);
        }

        Payment payment = new Payment();
        payment.setRazorpayOrderId(razorpayOrderId);
        payment.setAccountNumber(request.getAccountNumber());
        payment.setAmount(normalizedAmount);
        payment.setCurrency("INR");
        payment.setStatus(PaymentStatus.CREATED);
        payment.setDescription(request.getDescription());

        Payment savedPayment = paymentRepository.save(payment);

        return new PaymentOrderResponse(
                savedPayment.getId(),
                savedPayment.getRazorpayOrderId(),
                normalizedAmount,
                "INR",
                "CREATED",
                razorpayEnabled ? keyId : "DEMO"
        );
    }

    /**
     * Verifies a browser Razorpay Checkout callback signature and completes settlement idempotently.
     */
    @Transactional
    public Payment verifyCheckoutPayment(VerifyPaymentRequest request) {
        if (!razorpayEnabled) {
            throw new IllegalStateException("Razorpay live verification is disabled in demo mode");
        }
        try {
            JSONObject attributes = new JSONObject();
            attributes.put("razorpay_order_id", request.razorpayOrderId());
            attributes.put("razorpay_payment_id", request.razorpayPaymentId());
            attributes.put("razorpay_signature", request.razorpaySignature());
            boolean valid = Utils.verifyPaymentSignature(attributes, keySecret);
            if (!valid) {
                throw new InvalidWebhookSignatureException("Invalid Razorpay payment signature");
            }
        } catch (RazorpayException ex) {
            throw new InvalidWebhookSignatureException("Payment signature verification failed");
        }

        Payment payment = paymentRepository.findByRazorpayOrderIdForUpdate(request.razorpayOrderId())
                .orElseThrow(() -> new PaymentNotFoundException(
                        "Payment not found for order: " + request.razorpayOrderId()));
        return markPaymentCompleted(payment, request.razorpayPaymentId());
    }

    /**
     * Settles or fails a local demo order when Razorpay credentials are not active.
     */
    @Transactional
    public Payment completeDemoPayment(String paymentId, boolean succeed, String failureReason) {
        if (razorpayEnabled) {
            throw new IllegalStateException("Demo settlement is disabled when live Razorpay mode is active");
        }
        Payment payment = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found: " + paymentId));

        if (succeed) {
            String demoPayId = payment.getRazorpayPaymentId() != null
                    ? payment.getRazorpayPaymentId()
                    : "demo_pay_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            return markPaymentCompleted(payment, demoPayId);
        }
        String reason = (failureReason == null || failureReason.isBlank())
                ? "Simulated payment failure in demo mode"
                : failureReason.trim();
        return markPaymentFailed(payment, payment.getRazorpayPaymentId(), reason);
    }

    public void handleWebhook(String rawPayload, String signature) {
        verifySignature(rawPayload, signature);

        Map<String, Object> payload;
        try {
            payload = objectMapper.readValue(rawPayload, new TypeReference<>() {});
        } catch (JsonProcessingException ex) {
            throw new InvalidWebhookPayloadException("Invalid Razorpay webhook JSON payload");
        }

        String event = extractOptionalString(payload, "event");
        log.info("Received verified Razorpay webhook: {}", event);

        if ("payment.captured".equals(event)) {
            transactionTemplate.executeWithoutResult(status -> handlePaymentSuccess(payload));
        } else if ("payment.failed".equals(event)) {
            transactionTemplate.executeWithoutResult(status -> handlePaymentFailure(payload));
        } else {
            log.info("Ignoring unhandled Razorpay webhook event: {}", event);
        }
    }

    private void verifySignature(String rawPayload, String signature) {
        if (rawPayload == null || rawPayload.isBlank()) {
            throw new InvalidWebhookPayloadException("Empty Razorpay webhook payload");
        }
        if (signature == null || signature.isBlank()) {
            throw new InvalidWebhookSignatureException("Missing X-Razorpay-Signature header");
        }
        try {
            boolean valid = Utils.verifyWebhookSignature(rawPayload, signature, webhookSecret);
            if (!valid) {
                throw new InvalidWebhookSignatureException("Invalid Razorpay webhook signature");
            }
        } catch (RazorpayException ex) {
            throw new InvalidWebhookSignatureException("Webhook signature verification failed");
        }
    }

    private void handlePaymentSuccess(Map<String, Object> payload) {
        Map<String, Object> paymentData = extractPaymentData(payload);
        String orderId = requireString(paymentData, "order_id");
        String paymentId = requireString(paymentData, "id");

        Payment payment = paymentRepository.findByRazorpayOrderIdForUpdate(orderId)
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found for order: " + orderId));
        markPaymentCompleted(payment, paymentId);
    }

    private void handlePaymentFailure(Map<String, Object> payload) {
        Map<String, Object> paymentData = extractPaymentData(payload);
        String orderId = requireString(paymentData, "order_id");
        String paymentId = extractOptionalString(paymentData, "id");
        String failureReason = resolveFailureReason(paymentData);

        Payment payment = paymentRepository.findByRazorpayOrderIdForUpdate(orderId)
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found for order: " + orderId));
        markPaymentFailed(payment, paymentId, failureReason);
    }

    private Payment markPaymentCompleted(Payment payment, String razorpayPaymentId) {
        if (payment.getStatus() == PaymentStatus.COMPLETED) {
            log.info("Duplicate payment completion ignored for order: {}", payment.getRazorpayOrderId());
            return payment;
        }

        payment.setRazorpayPaymentId(razorpayPaymentId);
        payment.setStatus(PaymentStatus.COMPLETED);
        payment.setFailureReason(null);
        paymentRepository.save(payment);

        Map<String, Object> event = new HashMap<>();
        event.put("paymentId", payment.getId());
        event.put("accountNumber", payment.getAccountNumber());
        event.put("amount", payment.getAmount());
        event.put("razorpayPaymentId", razorpayPaymentId);

        publishAfterCommit(PAYMENT_COMPLETED_TOPIC, payment.getId(), event);
        log.info("Payment completed: {}", payment.getId());
        return payment;
    }

    private Payment markPaymentFailed(Payment payment, String razorpayPaymentId, String failureReason) {
        if (payment.getStatus() == PaymentStatus.COMPLETED) {
            log.warn("Ignoring payment failure for already COMPLETED order: {}", payment.getRazorpayOrderId());
            return payment;
        }
        if (payment.getStatus() == PaymentStatus.FAILED) {
            log.info("Duplicate payment failure ignored for order: {}", payment.getRazorpayOrderId());
            return payment;
        }

        if (razorpayPaymentId != null) {
            payment.setRazorpayPaymentId(razorpayPaymentId);
        }
        payment.setStatus(PaymentStatus.FAILED);
        payment.setFailureReason(failureReason);
        paymentRepository.save(payment);

        Map<String, Object> event = new HashMap<>();
        event.put("paymentId", payment.getId());
        event.put("accountNumber", payment.getAccountNumber());
        event.put("amount", payment.getAmount());
        event.put("reason", failureReason);

        publishAfterCommit(PAYMENT_FAILED_TOPIC, payment.getId(), event);
        log.warn("Payment failed: {} | reason: {}", payment.getId(), failureReason);
        return payment;
    }

    @Transactional(readOnly = true)
    public List<Payment> getRecentPaymentsForReconciliation() {
        return paymentRepository.findTop100ByOrderByCreatedAtDesc();
    }

    private void publishAfterCommit(String topic, String key, Object payload) {
        if (outboxService != null) {
            outboxService.enqueueAndScheduleAfterCommit(topic, key, payload);
            return;
        }
        Runnable sendTask = () -> kafkaTemplate.send(topic, key, payload)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Failed to publish Kafka event topic={} key={}: {}",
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractPaymentData(Map<String, Object> payload) {
        Object payloadObj = payload.get("payload");
        if (!(payloadObj instanceof Map<?, ?> payloadMap)) {
            throw new InvalidWebhookPayloadException("Missing 'payload' object in webhook");
        }
        Object paymentWrapperObj = payloadMap.get("payment");
        if (!(paymentWrapperObj instanceof Map<?, ?> paymentWrapper)) {
            throw new InvalidWebhookPayloadException("Missing 'payload.payment' object in webhook");
        }
        Object entityObj = paymentWrapper.get("entity");
        if (!(entityObj instanceof Map<?, ?>)) {
            throw new InvalidWebhookPayloadException("Missing 'payload.payment.entity' object in webhook");
        }
        return (Map<String, Object>) entityObj;
    }

    private String resolveFailureReason(Map<String, Object> paymentData) {
        String description = extractOptionalString(paymentData, "error_description");
        if (description != null) {
            return description;
        }
        String reason = extractOptionalString(paymentData, "error_reason");
        return reason != null ? reason : "Payment failed via Razorpay";
    }

    private String requireString(Map<String, Object> map, String key) {
        String val = extractOptionalString(map, key);
        if (val == null) {
            throw new InvalidWebhookPayloadException("Missing required field '" + key + "' in webhook payload");
        }
        return val;
    }

    private String extractOptionalString(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val == null) {
            return null;
        }
        String str = val.toString();
        return str.isBlank() ? null : str;
    }

    private BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidPaymentAmountException("Payment amount must be positive");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new InvalidPaymentAmountException("Payment amount must have at most 2 decimal places");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }
}
