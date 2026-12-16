package com.banking.paymentservice.service;

import com.banking.paymentservice.dto.CreatePaymentRequest;
import com.banking.paymentservice.dto.PaymentOrderResponse;
import com.banking.paymentservice.entity.Payment;
import com.banking.paymentservice.entity.PaymentStatus;
import com.banking.paymentservice.exception.InvalidPaymentAmountException;
import com.banking.paymentservice.exception.InvalidWebhookSignatureException;
import com.banking.paymentservice.repository.PaymentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.razorpay.Order;
import com.razorpay.OrderClient;
import com.razorpay.RazorpayClient;
import com.razorpay.Utils;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final String WEBHOOK_SECRET = "test_webhook_secret_123";

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Mock
    private RazorpayClient razorpayClient;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager noOpTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
        TransactionTemplate transactionTemplate = new TransactionTemplate(noOpTxManager);
        paymentService = new PaymentService(
                paymentRepository, kafkaTemplate, razorpayClient, new ObjectMapper(), transactionTemplate);
        ReflectionTestUtils.setField(paymentService, "keyId", "rzp_test_123");
        ReflectionTestUtils.setField(paymentService, "keySecret", WEBHOOK_SECRET);
        ReflectionTestUtils.setField(paymentService, "webhookSecret", WEBHOOK_SECRET);
        ReflectionTestUtils.setField(paymentService, "razorpayEnabled", true);
        lenient().when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
    }

    @Test
    void createPaymentOrderUsesExactCentConversionWithoutTruncation() throws Exception {
        assertThrows(InvalidPaymentAmountException.class,
                () -> paymentService.createPaymentOrder(
                        new CreatePaymentRequest("001", new BigDecimal("10.129"), "bad scale")));

        OrderClient orderClient = mock(OrderClient.class);
        razorpayClient.orders = orderClient;
        Order mockOrder = mock(Order.class);
        when(mockOrder.get("id")).thenReturn("order_abc");
        when(orderClient.create(any(JSONObject.class))).thenReturn(mockOrder);

        Payment saved = new Payment();
        saved.setId("pay-1");
        saved.setRazorpayOrderId("order_abc");
        saved.setAmount(new BigDecimal("250.50"));
        when(paymentRepository.save(any(Payment.class))).thenReturn(saved);

        PaymentOrderResponse resp = paymentService.createPaymentOrder(
                new CreatePaymentRequest("001", new BigDecimal("250.5"), "valid"));

        ArgumentCaptor<JSONObject> orderCaptor = ArgumentCaptor.forClass(JSONObject.class);
        verify(orderClient).create(orderCaptor.capture());
        assertEquals(25050L, orderCaptor.getValue().getLong("amount"));
        assertEquals("INR", orderCaptor.getValue().getString("currency"));
        assertEquals("order_abc", resp.getRazorpayOrderId());
        assertEquals("INR", resp.getCurrency());
    }

    @Test
    void createsLocalDemoOrderWithoutCallingRazorpayWhenProviderIsDisabled() throws Exception {
        ReflectionTestUtils.setField(paymentService, "razorpayEnabled", false);
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> {
            Payment payment = invocation.getArgument(0);
            payment.setId("demo-payment-1");
            return payment;
        });

        PaymentOrderResponse response = paymentService.createPaymentOrder(
                new CreatePaymentRequest("001", new BigDecimal("20.00"), "prototype"));

        assertEquals("demo-payment-1", response.getPaymentId());
        assertEquals("INR", response.getCurrency());
        assertEquals("DEMO", response.getRazorpayKeyId());
        assertEquals("CREATED", response.getStatus());
        org.junit.jupiter.api.Assertions.assertTrue(response.getRazorpayOrderId().startsWith("demo_order_"));
        verify(paymentRepository).save(any(Payment.class));
    }

    @Test
    void webhookRejectsInvalidSignatureAndIsIdempotentOnValidSignature() throws Exception {
        String rawPayload = "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":"
                + "{\"id\":\"pay_rzp_1\",\"order_id\":\"order_1\"}}}}";

        assertThrows(InvalidWebhookSignatureException.class,
                () -> paymentService.handleWebhook(rawPayload, "invalid_signature"));

        String validSignature = Utils.getHash(rawPayload, WEBHOOK_SECRET);

        Payment payment = new Payment();
        payment.setId("pay-1");
        payment.setAccountNumber("001");
        payment.setAmount(new BigDecimal("100.00"));
        payment.setRazorpayOrderId("order_1");
        payment.setStatus(PaymentStatus.CREATED);

        when(paymentRepository.findByRazorpayOrderIdForUpdate("order_1")).thenReturn(Optional.of(payment));

        paymentService.handleWebhook(rawPayload, validSignature);
        paymentService.handleWebhook(rawPayload, validSignature);

        assertEquals(PaymentStatus.COMPLETED, payment.getStatus());
        verify(kafkaTemplate, times(1)).send(eq("payment.completed"), eq("pay-1"), any());
    }

    @Test
    void verifyCheckoutPaymentValidatesSignatureAndCreditsOnce() throws Exception {
        Payment payment = new Payment();
        payment.setId("pay-checkout-1");
        payment.setAccountNumber("001");
        payment.setAmount(new BigDecimal("500.00"));
        payment.setRazorpayOrderId("order_live_1");
        payment.setStatus(PaymentStatus.CREATED);

        when(paymentRepository.findByRazorpayOrderIdForUpdate("order_live_1")).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        String badSig = "deadbeef";
        assertThrows(InvalidWebhookSignatureException.class,
                () -> paymentService.verifyCheckoutPayment(
                        new com.banking.paymentservice.dto.VerifyPaymentRequest(
                                "order_live_1", "pay_live_1", badSig)));

        String validSig = Utils.getHash("order_live_1|pay_live_1", WEBHOOK_SECRET);
        Payment verified = paymentService.verifyCheckoutPayment(
                new com.banking.paymentservice.dto.VerifyPaymentRequest(
                        "order_live_1", "pay_live_1", validSig));

        assertEquals(PaymentStatus.COMPLETED, verified.getStatus());
        assertEquals("pay_live_1", verified.getRazorpayPaymentId());
        verify(kafkaTemplate, times(1)).send(eq("payment.completed"), eq("pay-checkout-1"), any());
    }

    @Test
    void completeDemoPaymentSettlesDemoOrderAndEmitsEvent() {
        ReflectionTestUtils.setField(paymentService, "razorpayEnabled", false);
        Payment payment = new Payment();
        payment.setId("pay-demo-1");
        payment.setAccountNumber("001");
        payment.setAmount(new BigDecimal("200.00"));
        payment.setRazorpayOrderId("demo_order_1");
        payment.setStatus(PaymentStatus.CREATED);

        when(paymentRepository.findByIdForUpdate("pay-demo-1")).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Payment completed = paymentService.completeDemoPayment("pay-demo-1", true, null);
        assertEquals(PaymentStatus.COMPLETED, completed.getStatus());
        verify(kafkaTemplate, times(1)).send(eq("payment.completed"), eq("pay-demo-1"), any());
    }
}
