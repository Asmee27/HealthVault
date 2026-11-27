package com.hvault.backend.entity;

/**
 * Lifecycle states for a post-consultation Razorpay payment.
 */
public enum PaymentStatus {
    REQUESTED,
    ORDER_CREATED,
    PAID,
    FAILED,
    CANCELLED
}
