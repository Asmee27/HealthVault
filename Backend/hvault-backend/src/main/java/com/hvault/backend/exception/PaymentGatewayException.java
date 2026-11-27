package com.hvault.backend.exception;

/**
 * Thrown when Razorpay configuration is missing or the Razorpay API call fails.
 */
public class PaymentGatewayException extends RuntimeException {

    public PaymentGatewayException(String message) {
        super(message);
    }

    public PaymentGatewayException(String message, Throwable cause) {
        super(message, cause);
    }
}
