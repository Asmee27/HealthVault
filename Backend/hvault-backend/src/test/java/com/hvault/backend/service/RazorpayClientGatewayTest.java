package com.hvault.backend.service;

import com.hvault.backend.exception.PaymentGatewayException;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class RazorpayClientGatewayTest {

    @Test
    void verifiesRealHmacSignaturesForCheckoutAndWebhook() throws Exception {
        String keySecret = "test_key_secret_123";
        String webhookSecret = "test_webhook_secret_456";
        RazorpayClientGateway gateway = new RazorpayClientGateway("rzp_test_123", keySecret, webhookSecret);

        String orderId = "order_test_001";
        String paymentId = "pay_test_001";
        String checkoutSignature = hmacSha256Hex(orderId + "|" + paymentId, keySecret);

        assertTrue(gateway.verifyPaymentSignature(orderId, paymentId, checkoutSignature));
        assertFalse(gateway.verifyPaymentSignature(orderId, paymentId, "tampered_signature"));

        String rawPayload = "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_test_001\"}}}}";
        String webhookSignature = hmacSha256Hex(rawPayload, webhookSecret);

        assertTrue(gateway.verifyWebhookSignature(rawPayload, webhookSignature));
        assertFalse(gateway.verifyWebhookSignature(rawPayload, "invalid_webhook_sig"));
        assertEquals("rzp_test_123", gateway.getPublicKeyId());
    }

    @Test
    void throwsClearExceptionWhenSecretsAreMissing() {
        RazorpayClientGateway unconfigured = new RazorpayClientGateway("", "", "");

        assertThrows(PaymentGatewayException.class, unconfigured::getPublicKeyId);
        assertThrows(PaymentGatewayException.class, () -> unconfigured.createOrder(50000L, "INR", "rcpt_1"));
        assertThrows(PaymentGatewayException.class, () -> unconfigured.verifyWebhookSignature("{}", "sig"));
    }

    private String hmacSha256Hex(String data, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
