package com.hvault.backend.exception;

/**
 * Thrown when a payment state transition is invalid (for example cancelling a PAID request).
 */
public class PaymentConflictException extends RuntimeException {

    public PaymentConflictException(String message) {
        super(message);
    }
}
