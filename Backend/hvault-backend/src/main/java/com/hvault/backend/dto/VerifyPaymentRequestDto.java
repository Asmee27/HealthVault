package com.hvault.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Payload sent from the patient frontend after Razorpay checkout completes.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VerifyPaymentRequestDto {

    @NotNull(message = "Payment ID is required")
    private Long paymentId;

    @NotBlank(message = "Razorpay order ID is required")
    private String razorpayOrderId;

    @NotBlank(message = "Razorpay payment ID is required")
    private String razorpayPaymentId;

    @NotBlank(message = "Razorpay signature is required")
    private String razorpaySignature;
}
