package com.hvault.backend.dto;

import com.hvault.backend.entity.ConsultationPayment;
import com.hvault.backend.entity.PaymentStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Safe payment view returned to doctor and patient dashboards without exposing User entities or secrets.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentResponseDto {

    private Long id;
    private Long doctorId;
    private String doctorName;
    private Long patientId;
    private String patientName;
    private Long amountPaise;
    private BigDecimal amountRupees;
    private String currency;
    private String consultationNote;
    private PaymentStatus status;
    private String razorpayOrderId;
    private String razorpayPaymentId;
    private String failureReason;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime paidAt;

    public static PaymentResponseDto fromEntity(ConsultationPayment payment) {
        return PaymentResponseDto.builder()
                .id(payment.getId())
                .doctorId(payment.getDoctor().getId())
                .doctorName(payment.getDoctor().getFullName())
                .patientId(payment.getPatient().getId())
                .patientName(payment.getPatient().getFullName())
                .amountPaise(payment.getAmountPaise())
                .amountRupees(BigDecimal.valueOf(payment.getAmountPaise(), 2))
                .currency(payment.getCurrency())
                .consultationNote(payment.getConsultationNote())
                .status(payment.getStatus())
                .razorpayOrderId(payment.getRazorpayOrderId())
                .razorpayPaymentId(payment.getRazorpayPaymentId())
                .failureReason(payment.getFailureReason())
                .createdAt(payment.getCreatedAt())
                .updatedAt(payment.getUpdatedAt())
                .paidAt(payment.getPaidAt())
                .build();
    }
}
