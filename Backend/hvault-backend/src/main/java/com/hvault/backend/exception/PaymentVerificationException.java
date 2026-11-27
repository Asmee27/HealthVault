package com.hvault.backend.exception;

/**
 * Thrown when Razorpay signature, amount, or status verification fails.
 */
public class PaymentVerificationException extends RuntimeException {

    public PaymentVerificationException(String message) {
        super(message);
    }
}
