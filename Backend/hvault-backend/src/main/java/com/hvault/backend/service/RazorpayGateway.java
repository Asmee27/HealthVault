package com.hvault.backend.service;

/**
 * Abstraction over Razorpay SDK operations for order creation, payment lookup,
 * and HMAC-SHA256 signature verification.
 */
public interface RazorpayGateway {

    String getPublicKeyId();

    RazorpayOrderInfo createOrder(long amountPaise, String currency, String receipt);

    RazorpayOrderInfo fetchOrder(String orderId);

    RazorpayPaymentInfo fetchPayment(String paymentId);

    boolean verifyPaymentSignature(String orderId, String paymentId, String signature);

    boolean verifyWebhookSignature(String rawPayload, String signature);

    record RazorpayOrderInfo(String orderId, long amountPaise, String currency, String status) {
    }

    record RazorpayPaymentInfo(String paymentId, String orderId, long amountPaise, String currency, String status) {
    }
}
