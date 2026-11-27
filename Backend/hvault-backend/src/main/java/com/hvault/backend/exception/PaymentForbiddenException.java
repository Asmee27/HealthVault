package com.hvault.backend.exception;

/**
 * Thrown when an authenticated user lacks the required role or ownership for a payment operation.
 */
public class PaymentForbiddenException extends RuntimeException {

    public PaymentForbiddenException(String message) {
        super(message);
    }
}
