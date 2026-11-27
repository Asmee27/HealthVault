package com.hvault.backend.dto;

import com.hvault.backend.entity.PaymentStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Checkout payload returned to the owning patient after creating or reusing a Razorpay order.
 * Never exposes Razorpay secrets.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RazorpayOrderResponseDto {

    private Long paymentId;
    private String orderId;
    private Long amount;
    private BigDecimal amountRupees;
    private String currency;
    private String keyId;
    private String consultationNote;
    private PaymentStatus status;
    private Long doctorId;
    private String doctorName;
    private Long patientId;
    private String patientName;
    private String patientEmail;
    private String patientMobile;
}
