package com.hvault.backend.controller;

import com.hvault.backend.dto.PaymentResponseDto;
import com.hvault.backend.dto.RazorpayOrderResponseDto;
import com.hvault.backend.entity.PaymentStatus;
import com.hvault.backend.exception.PaymentConflictException;
import com.hvault.backend.exception.PaymentExceptionHandler;
import com.hvault.backend.exception.PaymentForbiddenException;
import com.hvault.backend.exception.PaymentVerificationException;
import com.hvault.backend.security.CustomUserDetailsService;
import com.hvault.backend.security.SecurityConfig;
import com.hvault.backend.service.PaymentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PaymentController.class)
@Import({SecurityConfig.class, PaymentExceptionHandler.class})
class PaymentControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PaymentService paymentService;

    @MockitoBean
    private CustomUserDetailsService customUserDetailsService;

    @Test
    void unauthenticatedRequestsToProtectedPaymentEndpointsAreRejected() throws Exception {
        mockMvc.perform(post("/api/payments/doctor/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"qrToken\":\"qr-1\",\"amountRupees\":500}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/payments/doctor/patients/qr-1"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/payments/patient/history"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/payments/doctor/requests/1/cancel"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/payments/patient/1/create-order"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/payments/patient/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\":1,\"razorpayOrderId\":\"ord\",\"razorpayPaymentId\":\"pay\",\"razorpaySignature\":\"sig\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = "patient@hvault.test", roles = "PATIENT")
    void patientCannotAccessDoctorEndpoints() throws Exception {
        mockMvc.perform(post("/api/payments/doctor/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"qrToken\":\"qr-1\",\"amountRupees\":500}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/payments/doctor/patients/qr-1"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/payments/doctor/requests/1/cancel"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "doctor@hvault.test", roles = "DOCTOR")
    void doctorCannotAccessPatientEndpoints() throws Exception {
        mockMvc.perform(get("/api/payments/patient/history"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/payments/patient/1/create-order"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/payments/patient/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\":1,\"razorpayOrderId\":\"ord\",\"razorpayPaymentId\":\"pay\",\"razorpaySignature\":\"sig\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "doctor@hvault.test", roles = "DOCTOR")
    void doctorCreateRequestUsesAuthenticatedPrincipalAndReturnsSafeDto() throws Exception {
        PaymentResponseDto dto = PaymentResponseDto.builder()
                .id(12L)
                .doctorId(10L)
                .doctorName("Dr. Meera")
                .patientId(20L)
                .patientName("Aarav")
                .amountPaise(50000L)
                .amountRupees(new BigDecimal("500.00"))
                .currency("INR")
                .consultationNote("Consultation fee")
                .status(PaymentStatus.REQUESTED)
                .createdAt(LocalDateTime.now())
                .build();

        when(paymentService.createPaymentRequest(eq("doctor@hvault.test"), any())).thenReturn(dto);

        mockMvc.perform(post("/api/payments/doctor/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"qrToken\":\"patient-qr-20\",\"amountRupees\":500.00,\"consultationNote\":\"Consultation fee\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(12))
                .andExpect(jsonPath("$.amountPaise").value(50000))
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.qrToken").doesNotExist());

        verify(paymentService).createPaymentRequest(eq("doctor@hvault.test"), any());
    }

    @Test
    @WithMockUser(username = "doctor@hvault.test", roles = "DOCTOR")
    void invalidAmountIsRejectedWithBadRequest() throws Exception {
        mockMvc.perform(post("/api/payments/doctor/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"qrToken\":\"patient-qr-20\",\"amountRupees\":0}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "patient@hvault.test", roles = "PATIENT")
    void patientCanCreateOrderVerifyAndViewHistory() throws Exception {
        when(paymentService.getPatientHistory("patient@hvault.test")).thenReturn(List.of());
        mockMvc.perform(get("/api/payments/patient/history"))
                .andExpect(status().isOk());

        RazorpayOrderResponseDto orderDto = RazorpayOrderResponseDto.builder()
                .paymentId(12L)
                .orderId("order_xyz")
                .amount(50000L)
                .amountRupees(new BigDecimal("500.00"))
                .currency("INR")
                .keyId("rzp_test_key")
                .status(PaymentStatus.ORDER_CREATED)
                .build();
        when(paymentService.createOrder("patient@hvault.test", 12L)).thenReturn(orderDto);

        mockMvc.perform(post("/api/payments/patient/12/create-order"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value("order_xyz"))
                .andExpect(jsonPath("$.keyId").value("rzp_test_key"))
                .andExpect(jsonPath("$.keySecret").doesNotExist());

        when(paymentService.verifyPayment(eq("patient@hvault.test"), any()))
                .thenThrow(new PaymentVerificationException("Invalid signature"));

        mockMvc.perform(post("/api/payments/patient/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\":12,\"razorpayOrderId\":\"order_xyz\",\"razorpayPaymentId\":\"pay_1\",\"razorpaySignature\":\"bad\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void webhookIsReachableWithoutBasicAuthAndValidatesSignature() throws Exception {
        when(paymentService.handleWebhook("{\"event\":\"payment.captured\"}", "valid_sig"))
                .thenReturn(Map.of("status", "processed"));

        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Razorpay-Signature", "valid_sig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"event\":\"payment.captured\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("processed"));

        when(paymentService.handleWebhook("{\"event\":\"payment.captured\"}", "invalid_sig"))
                .thenThrow(new PaymentVerificationException("Invalid Razorpay webhook signature"));

        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Razorpay-Signature", "invalid_sig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"event\":\"payment.captured\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "doctor@hvault.test", roles = "DOCTOR")
    void cancelReturnsForbiddenAndConflictFromServiceExceptions() throws Exception {
        when(paymentService.cancelPaymentRequest("doctor@hvault.test", 5L))
                .thenThrow(new PaymentForbiddenException("Not owner"));

        mockMvc.perform(post("/api/payments/doctor/requests/5/cancel"))
                .andExpect(status().isForbidden());

        when(paymentService.cancelPaymentRequest("doctor@hvault.test", 6L))
                .thenThrow(new PaymentConflictException("Already paid"));

        mockMvc.perform(post("/api/payments/doctor/requests/6/cancel"))
                .andExpect(status().isConflict());
    }
}
