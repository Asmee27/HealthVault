package com.hvault.backend.controller;

import com.hvault.backend.dto.CreatePaymentRequestDto;
import com.hvault.backend.dto.PaymentResponseDto;
import com.hvault.backend.dto.RazorpayOrderResponseDto;
import com.hvault.backend.dto.VerifyPaymentRequestDto;
import com.hvault.backend.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST endpoints for post-consultation payment requests, Razorpay checkout/webhooks, and history.
 */
@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/doctor/requests")
    public ResponseEntity<PaymentResponseDto> createPaymentRequest(
            Authentication authentication,
            @Valid @RequestBody CreatePaymentRequestDto request) {
        PaymentResponseDto created = paymentService.createPaymentRequest(authentication.getName(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/doctor/patients/{qrToken}")
    public ResponseEntity<List<PaymentResponseDto>> getDoctorPatientHistory(
            Authentication authentication,
            @PathVariable String qrToken) {
        return ResponseEntity.ok(
                paymentService.getDoctorPatientHistory(authentication.getName(), qrToken)
        );
    }

    @PostMapping("/doctor/requests/{paymentId}/cancel")
    public ResponseEntity<PaymentResponseDto> cancelPaymentRequest(
            Authentication authentication,
            @PathVariable Long paymentId) {
        return ResponseEntity.ok(
                paymentService.cancelPaymentRequest(authentication.getName(), paymentId)
        );
    }

    @GetMapping("/patient/history")
    public ResponseEntity<List<PaymentResponseDto>> getPatientHistory(Authentication authentication) {
        return ResponseEntity.ok(
                paymentService.getPatientHistory(authentication.getName())
        );
    }

    @PostMapping("/patient/{paymentId}/create-order")
    public ResponseEntity<RazorpayOrderResponseDto> createOrder(
            Authentication authentication,
            @PathVariable Long paymentId) {
        return ResponseEntity.ok(
                paymentService.createOrder(authentication.getName(), paymentId)
        );
    }

    @PostMapping("/patient/verify")
    public ResponseEntity<PaymentResponseDto> verifyPayment(
            Authentication authentication,
            @Valid @RequestBody VerifyPaymentRequestDto request) {
        return ResponseEntity.ok(
                paymentService.verifyPayment(authentication.getName(), request)
        );
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, String>> handleWebhook(
            @RequestBody String rawPayload,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature) {
        return ResponseEntity.ok(
                paymentService.handleWebhook(rawPayload, signature)
        );
    }
}
