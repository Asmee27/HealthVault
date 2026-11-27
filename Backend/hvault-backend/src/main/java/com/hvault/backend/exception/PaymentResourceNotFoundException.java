package com.hvault.backend.exception;

/**
 * Thrown when a requested payment record or scanned patient QR token does not exist.
 */
public class PaymentResourceNotFoundException extends RuntimeException {

    public PaymentResourceNotFoundException(String message) {
        super(message);
    }
}
