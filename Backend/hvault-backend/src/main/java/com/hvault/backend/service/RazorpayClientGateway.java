package com.hvault.backend.service;

import com.hvault.backend.exception.PaymentGatewayException;
import com.razorpay.Order;
import com.razorpay.Payment;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Production Razorpay gateway backed by the Razorpay Java SDK and environment-injected credentials.
 */
@Service
public class RazorpayClientGateway implements RazorpayGateway {

    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;

    public RazorpayClientGateway(
            @Value("${razorpay.key.id:}") String keyId,
            @Value("${razorpay.key.secret:}") String keySecret,
            @Value("${razorpay.webhook.secret:}") String webhookSecret) {
        this.keyId = keyId == null ? "" : keyId.trim();
        this.keySecret = keySecret == null ? "" : keySecret.trim();
        this.webhookSecret = webhookSecret == null ? "" : webhookSecret.trim();
    }

    @Override
    public String getPublicKeyId() {
        ensureApiCredentials();
        return keyId;
    }

    @Override
    public RazorpayOrderInfo createOrder(long amountPaise, String currency, String receipt) {
        RazorpayClient client = buildClient();
        try {
            JSONObject request = new JSONObject();
            request.put("amount", amountPaise);
            request.put("currency", currency);
            request.put("receipt", receipt);
            request.put("payment_capture", 1);

            Order order = client.orders.create(request);
            return toOrderInfo(order);
        } catch (RazorpayException ex) {
            throw new PaymentGatewayException("Failed to create Razorpay order", ex);
        }
    }

    @Override
    public RazorpayOrderInfo fetchOrder(String orderId) {
        RazorpayClient client = buildClient();
        try {
            Order order = client.orders.fetch(orderId);
            return toOrderInfo(order);
        } catch (RazorpayException ex) {
            throw new PaymentGatewayException("Failed to fetch Razorpay order", ex);
        }
    }

    @Override
    public RazorpayPaymentInfo fetchPayment(String paymentId) {
        RazorpayClient client = buildClient();
        try {
            Payment payment = client.payments.fetch(paymentId);
            String fetchedId = payment.get("id");
            Object orderIdObj = payment.get("order_id");
            String orderId = orderIdObj == null || orderIdObj == JSONObject.NULL ? null : orderIdObj.toString();
            long amount = ((Number) payment.get("amount")).longValue();
            String currency = payment.get("currency");
            String status = payment.get("status");
            return new RazorpayPaymentInfo(fetchedId, orderId, amount, currency, status);
        } catch (RazorpayException ex) {
            throw new PaymentGatewayException("Failed to fetch Razorpay payment details", ex);
        }
    }

    @Override
    public boolean verifyPaymentSignature(String orderId, String paymentId, String signature) {
        ensureApiCredentials();
        try {
            JSONObject options = new JSONObject();
            options.put("razorpay_order_id", orderId);
            options.put("razorpay_payment_id", paymentId);
            options.put("razorpay_signature", signature);
            return Utils.verifyPaymentSignature(options, keySecret);
        } catch (RazorpayException ex) {
            return false;
        }
    }

    @Override
    public boolean verifyWebhookSignature(String rawPayload, String signature) {
        if (webhookSecret.isBlank()) {
            throw new PaymentGatewayException("Razorpay webhook secret is not configured");
        }
        if (rawPayload == null || signature == null || signature.isBlank()) {
            return false;
        }
        try {
            return Utils.verifyWebhookSignature(rawPayload, signature, webhookSecret);
        } catch (RazorpayException ex) {
            return false;
        }
    }

    private RazorpayClient buildClient() {
        ensureApiCredentials();
        try {
            return new RazorpayClient(keyId, keySecret);
        } catch (RazorpayException ex) {
            throw new PaymentGatewayException("Failed to initialize Razorpay client", ex);
        }
    }

    private void ensureApiCredentials() {
        if (keyId.isBlank() || keySecret.isBlank()) {
            throw new PaymentGatewayException("Razorpay API credentials are not configured");
        }
    }

    private RazorpayOrderInfo toOrderInfo(Order order) {
        String id = order.get("id");
        long amount = ((Number) order.get("amount")).longValue();
        String currency = order.get("currency");
        String status = order.get("status");
        return new RazorpayOrderInfo(id, amount, currency, status);
    }
}
