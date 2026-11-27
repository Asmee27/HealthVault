package com.hvault.backend.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Request payload used by an authenticated doctor to create a post-consultation payment request.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CreatePaymentRequestDto {

    @NotBlank(message = "Patient QR token is required")
    private String qrToken;

    @NotNull(message = "Amount in rupees is required")
    @DecimalMin(value = "0.01", message = "Amount must be greater than zero")
    @Digits(integer = 10, fraction = 2, message = "Amount can have at most 2 decimal places")
    private BigDecimal amountRupees;

    @Size(max = 500, message = "Consultation note cannot exceed 500 characters")
    private String consultationNote;
}
