package com.hvault.backend.service;

import com.hvault.backend.dto.CreatePaymentRequestDto;
import com.hvault.backend.dto.PaymentResponseDto;
import com.hvault.backend.dto.RazorpayOrderResponseDto;
import com.hvault.backend.dto.VerifyPaymentRequestDto;
import com.hvault.backend.entity.ConsultationPayment;
import com.hvault.backend.entity.PaymentStatus;
import com.hvault.backend.entity.Role;
import com.hvault.backend.entity.User;
import com.hvault.backend.exception.PaymentConflictException;
import com.hvault.backend.exception.PaymentForbiddenException;
import com.hvault.backend.exception.PaymentResourceNotFoundException;
import com.hvault.backend.exception.PaymentVerificationException;
import com.hvault.backend.repository.ConsultationPaymentRepository;
import com.hvault.backend.repository.PushSubscriptionRepository;
import com.hvault.backend.repository.UserRepository;
import com.hvault.backend.service.RazorpayGateway.RazorpayOrderInfo;
import com.hvault.backend.service.RazorpayGateway.RazorpayPaymentInfo;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Handles post-consultation payment requests, Razorpay orders/verification/webhooks,
 * role-scoped histories, and patient Web Push notifications.
 */
@Service
public class PaymentService {

    private static final Logger logger = LoggerFactory.getLogger(PaymentService.class);

    private final ConsultationPaymentRepository paymentRepository;
    private final UserRepository userRepository;
    private final RazorpayGateway razorpayGateway;
    private final PushSubscriptionRepository pushSubscriptionRepository;
    private final WebPushService webPushService;

    public PaymentService(
            ConsultationPaymentRepository paymentRepository,
            UserRepository userRepository,
            RazorpayGateway razorpayGateway,
            PushSubscriptionRepository pushSubscriptionRepository,
            WebPushService webPushService) {
        this.paymentRepository = paymentRepository;
        this.userRepository = userRepository;
        this.razorpayGateway = razorpayGateway;
        this.pushSubscriptionRepository = pushSubscriptionRepository;
        this.webPushService = webPushService;
    }

    /**
     * Creates a payment request from the authenticated doctor to the patient identified by qrToken.
     */
    @Transactional
    public PaymentResponseDto createPaymentRequest(String doctorIdentifier, CreatePaymentRequestDto request) {
        User doctor = resolveAuthenticatedUser(doctorIdentifier, Role.DOCTOR);
        User patient = resolvePatientByQrToken(request.getQrToken());

        if (doctor.getId().equals(patient.getId())) {
            throw new IllegalArgumentException("Doctor and patient cannot be the same user");
        }

        long amountPaise = convertRupeesToPaise(request.getAmountRupees());
        String trimmedNote = normalizeNote(request.getConsultationNote());

        ConsultationPayment payment = ConsultationPayment.builder()
                .doctor(doctor)
                .patient(patient)
                .amountPaise(amountPaise)
                .currency("INR")
                .consultationNote(trimmedNote)
                .status(PaymentStatus.REQUESTED)
                .build();

        ConsultationPayment saved = paymentRepository.save(payment);
        notifyPatient(
                patient,
                "Consultation Payment Request",
                "Dr. " + doctor.getFullName() + " requested ₹"
                        + BigDecimal.valueOf(amountPaise, 2) + " for your consultation."
        );
        return PaymentResponseDto.fromEntity(saved);
    }

    /**
     * Returns payment history strictly between the authenticated doctor and the scanned patient.
     */
    @Transactional(readOnly = true)
    public List<PaymentResponseDto> getDoctorPatientHistory(String doctorIdentifier, String qrToken) {
        User doctor = resolveAuthenticatedUser(doctorIdentifier, Role.DOCTOR);
        User patient = resolvePatientByQrToken(qrToken);

        return paymentRepository
                .findByDoctorIdAndPatientIdOrderByCreatedAtDesc(doctor.getId(), patient.getId())
                .stream()
                .map(PaymentResponseDto::fromEntity)
                .toList();
    }

    /**
     * Returns payment history across all doctors for the authenticated patient.
     */
    @Transactional(readOnly = true)
    public List<PaymentResponseDto> getPatientHistory(String patientIdentifier) {
        User patient = resolveAuthenticatedUser(patientIdentifier, Role.PATIENT);

        return paymentRepository
                .findByPatientIdOrderByCreatedAtDesc(patient.getId())
                .stream()
                .map(PaymentResponseDto::fromEntity)
                .toList();
    }

    /**
     * Cancels an unpaid payment request created by the authenticated doctor.
     */
    @Transactional
    public PaymentResponseDto cancelPaymentRequest(String doctorIdentifier, Long paymentId) {
        User doctor = resolveAuthenticatedUser(doctorIdentifier, Role.DOCTOR);

        ConsultationPayment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentResourceNotFoundException("Payment request not found"));

        if (!payment.getDoctor().getId().equals(doctor.getId())) {
            throw new PaymentForbiddenException("You can only cancel your own payment requests");
        }

        if (payment.getStatus() == PaymentStatus.PAID) {
            throw new PaymentConflictException("Paid payments cannot be cancelled");
        }
        if (payment.getStatus() == PaymentStatus.CANCELLED) {
            throw new PaymentConflictException("Payment request is already cancelled");
        }

        payment.setStatus(PaymentStatus.CANCELLED);
        ConsultationPayment updated = paymentRepository.save(payment);
        return PaymentResponseDto.fromEntity(updated);
    }

    /**
     * Creates or reuses a Razorpay order for the owning authenticated patient.
     */
    @Transactional
    public RazorpayOrderResponseDto createOrder(String patientIdentifier, Long paymentId) {
        User patient = resolveAuthenticatedUser(patientIdentifier, Role.PATIENT);

        ConsultationPayment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentResourceNotFoundException("Payment request not found"));

        if (!payment.getPatient().getId().equals(patient.getId())) {
            throw new PaymentForbiddenException("You can only pay your own payment requests");
        }

        if (payment.getStatus() == PaymentStatus.PAID) {
            throw new PaymentConflictException("Payment has already been completed");
        }
        if (payment.getStatus() == PaymentStatus.CANCELLED) {
            throw new PaymentConflictException("Cancelled payment request cannot be paid");
        }

        String orderIdToUse = null;
        if (payment.getStatus() == PaymentStatus.ORDER_CREATED
                && payment.getRazorpayOrderId() != null
                && !payment.getRazorpayOrderId().isBlank()) {
            RazorpayOrderInfo existing = razorpayGateway.fetchOrder(payment.getRazorpayOrderId());
            if ("paid".equalsIgnoreCase(existing.status())) {
                throw new PaymentConflictException("Razorpay order is already paid; please verify payment");
            }
            if (("created".equalsIgnoreCase(existing.status()) || "attempted".equalsIgnoreCase(existing.status()))
                    && existing.amountPaise() == payment.getAmountPaise()
                    && payment.getCurrency().equalsIgnoreCase(existing.currency())) {
                orderIdToUse = existing.orderId();
            }
        }

        if (orderIdToUse == null) {
            RazorpayOrderInfo createdOrder = razorpayGateway.createOrder(
                    payment.getAmountPaise(),
                    payment.getCurrency(),
                    "hv_pay_" + payment.getId()
            );
            orderIdToUse = createdOrder.orderId();
            payment.setRazorpayOrderId(orderIdToUse);
            payment.setStatus(PaymentStatus.ORDER_CREATED);
            payment.setFailureReason(null);
            payment = paymentRepository.save(payment);
        }

        return RazorpayOrderResponseDto.builder()
                .paymentId(payment.getId())
                .orderId(orderIdToUse)
                .amount(payment.getAmountPaise())
                .amountRupees(BigDecimal.valueOf(payment.getAmountPaise(), 2))
                .currency(payment.getCurrency())
                .keyId(razorpayGateway.getPublicKeyId())
                .consultationNote(payment.getConsultationNote())
                .status(payment.getStatus())
                .doctorId(payment.getDoctor().getId())
                .doctorName(payment.getDoctor().getFullName())
                .patientId(patient.getId())
                .patientName(patient.getFullName())
                .patientEmail(patient.getEmail())
                .patientMobile(patient.getMobileNumber())
                .build();
    }

    /**
     * Verifies Razorpay checkout signature, fetched payment status, and amount idempotently.
     */
    @Transactional(noRollbackFor = PaymentVerificationException.class)
    public PaymentResponseDto verifyPayment(String patientIdentifier, VerifyPaymentRequestDto request) {
        User patient = resolveAuthenticatedUser(patientIdentifier, Role.PATIENT);

        ConsultationPayment payment = paymentRepository.findById(request.getPaymentId())
                .orElseThrow(() -> new PaymentResourceNotFoundException("Payment request not found"));

        if (!payment.getPatient().getId().equals(patient.getId())) {
            throw new PaymentForbiddenException("You can only verify your own payments");
        }

        if (payment.getStatus() == PaymentStatus.CANCELLED) {
            throw new PaymentConflictException("Cancelled payment cannot be verified");
        }

        if (payment.getRazorpayOrderId() == null
                || !payment.getRazorpayOrderId().equals(request.getRazorpayOrderId())) {
            throw new PaymentVerificationException("Razorpay order ID does not match this payment request");
        }

        if (payment.getStatus() == PaymentStatus.PAID) {
            if (request.getRazorpayPaymentId().equals(payment.getRazorpayPaymentId())) {
                return PaymentResponseDto.fromEntity(payment);
            }
            throw new PaymentConflictException("Payment is already completed with another Razorpay transaction");
        }

        boolean validSignature = razorpayGateway.verifyPaymentSignature(
                request.getRazorpayOrderId(),
                request.getRazorpayPaymentId(),
                request.getRazorpaySignature()
        );
        if (!validSignature) {
            recordFailure(payment, null, "Invalid Razorpay payment signature");
            throw new PaymentVerificationException("Invalid Razorpay payment signature");
        }

        RazorpayPaymentInfo fetched = razorpayGateway.fetchPayment(request.getRazorpayPaymentId());
        if (fetched.orderId() == null || !fetched.orderId().equals(payment.getRazorpayOrderId())) {
            recordFailure(payment, null, "Fetched Razorpay payment order mismatch");
            throw new PaymentVerificationException("Razorpay payment does not belong to this order");
        }
        if (fetched.amountPaise() != payment.getAmountPaise()
                || !payment.getCurrency().equalsIgnoreCase(fetched.currency())) {
            recordFailure(payment, null, "Payment amount or currency mismatch");
            throw new PaymentVerificationException("Payment amount or currency does not match request");
        }
        if ("failed".equalsIgnoreCase(fetched.status())) {
            recordFailure(payment, fetched.paymentId(), "Razorpay payment failed");
            throw new PaymentVerificationException("Razorpay payment is in failed state");
        }
        if (!"captured".equalsIgnoreCase(fetched.status())) {
            throw new PaymentConflictException("Payment is not captured yet (status: " + fetched.status() + ")");
        }

        ConsultationPayment paid = markAsPaid(payment, fetched.paymentId(), request.getRazorpaySignature());
        return PaymentResponseDto.fromEntity(paid);
    }

    /**
     * Verifies Razorpay webhook HMAC-SHA256 signature and processes payment lifecycle events idempotently.
     */
    @Transactional(noRollbackFor = PaymentVerificationException.class)
    public Map<String, String> handleWebhook(String rawPayload, String signature) {
        if (!razorpayGateway.verifyWebhookSignature(rawPayload, signature)) {
            throw new PaymentVerificationException("Invalid Razorpay webhook signature");
        }

        JSONObject root = new JSONObject(rawPayload);
        String event = root.optString("event", "");
        JSONObject payload = root.optJSONObject("payload");
        if (payload == null) {
            return Map.of("status", "ignored");
        }

        JSONObject paymentEntity = extractEntity(payload, "payment");
        JSONObject orderEntity = extractEntity(payload, "order");

        String orderId = paymentEntity != null ? paymentEntity.optString("order_id", "") : "";
        if (orderId.isBlank() && orderEntity != null) {
            orderId = orderEntity.optString("id", "");
        }
        if (orderId.isBlank()) {
            return Map.of("status", "ignored");
        }

        ConsultationPayment payment = paymentRepository.findByRazorpayOrderId(orderId).orElse(null);
        if (payment == null) {
            return Map.of("status", "ignored");
        }

        // Never allow duplicate processing or a failed event to overwrite PAID.
        if (payment.getStatus() == PaymentStatus.PAID) {
            return Map.of("status", "already_paid");
        }

        if ("payment.captured".equals(event) || "order.paid".equals(event)) {
            long webhookAmount = resolveWebhookAmount(paymentEntity, orderEntity);
            String webhookCurrency = resolveWebhookCurrency(paymentEntity, orderEntity);
            String razorpayPaymentId = paymentEntity != null ? paymentEntity.optString("id", "") : "";

            if (webhookAmount != payment.getAmountPaise()
                    || !payment.getCurrency().equalsIgnoreCase(webhookCurrency)) {
                recordFailure(payment, null, "Webhook amount or currency mismatch");
                throw new PaymentVerificationException("Webhook amount or currency mismatch");
            }

            markAsPaid(payment, razorpayPaymentId.isBlank() ? null : razorpayPaymentId, null);
            return Map.of("status", "processed");
        }

        if ("payment.failed".equals(event)) {
            if (payment.getStatus() == PaymentStatus.CANCELLED) {
                return Map.of("status", "ignored");
            }
            String razorpayPaymentId = paymentEntity != null ? paymentEntity.optString("id", "") : "";
            String reason = resolveFailureReason(paymentEntity);
            if (payment.getStatus() == PaymentStatus.FAILED
                    && reason.equals(payment.getFailureReason())) {
                return Map.of("status", "already_failed");
            }
            recordFailure(payment, razorpayPaymentId.isBlank() ? null : razorpayPaymentId, reason);
            return Map.of("status", "failed_recorded");
        }

        return Map.of("status", "ignored");
    }

    long convertRupeesToPaise(BigDecimal amountRupees) {
        if (amountRupees == null || amountRupees.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero");
        }
        BigDecimal normalized = amountRupees.stripTrailingZeros();
        if (normalized.scale() > 2) {
            throw new IllegalArgumentException("Amount can have at most 2 decimal places");
        }
        try {
            return normalized.movePointRight(2).longValueExact();
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Amount is out of supported range");
        }
    }

    private ConsultationPayment markAsPaid(
            ConsultationPayment payment,
            String razorpayPaymentId,
            String razorpaySignature) {
        payment.setStatus(PaymentStatus.PAID);
        if (razorpayPaymentId != null && !razorpayPaymentId.isBlank()) {
            payment.setRazorpayPaymentId(razorpayPaymentId);
        }
        if (razorpaySignature != null && !razorpaySignature.isBlank()) {
            payment.setRazorpaySignature(razorpaySignature);
        }
        payment.setFailureReason(null);
        if (payment.getPaidAt() == null) {
            payment.setPaidAt(LocalDateTime.now());
        }
        ConsultationPayment saved = paymentRepository.save(payment);
        notifyPatient(
                saved.getPatient(),
                "Payment Successful",
                "Your payment of ₹" + BigDecimal.valueOf(saved.getAmountPaise(), 2)
                        + " to Dr. " + saved.getDoctor().getFullName() + " is confirmed."
        );
        return saved;
    }

    private void recordFailure(ConsultationPayment payment, String razorpayPaymentId, String reason) {
        if (payment.getStatus() == PaymentStatus.PAID) {
            return;
        }
        payment.setStatus(PaymentStatus.FAILED);
        if (razorpayPaymentId != null && !razorpayPaymentId.isBlank()) {
            payment.setRazorpayPaymentId(razorpayPaymentId);
        }
        payment.setFailureReason(truncate(reason, 255));
        paymentRepository.save(payment);
    }

    private void notifyPatient(User patient, String title, String body) {
        try {
            pushSubscriptionRepository.findByPatient(patient).ifPresent(subscription -> {
                String message = new JSONObject(Map.of(
                        "title", title,
                        "body", body,
                        "url", "/payments"
                )).toString();
                webPushService.sendNotification(
                        subscription.getEndpoint(),
                        subscription.getP256dh(),
                        subscription.getAuth(),
                        message
                );
            });
        } catch (Exception ex) {
            logger.warn("Non-blocking Web Push notification failed for patient {}: {}", patient.getId(), ex.getMessage());
        }
    }

    private JSONObject extractEntity(JSONObject payload, String key) {
        JSONObject wrapper = payload.optJSONObject(key);
        return wrapper != null ? wrapper.optJSONObject("entity") : null;
    }

    private long resolveWebhookAmount(JSONObject paymentEntity, JSONObject orderEntity) {
        if (paymentEntity != null && paymentEntity.has("amount")) {
            return paymentEntity.optLong("amount", -1L);
        }
        if (orderEntity != null && orderEntity.has("amount")) {
            return orderEntity.optLong("amount", -1L);
        }
        return -1L;
    }

    private String resolveWebhookCurrency(JSONObject paymentEntity, JSONObject orderEntity) {
        if (paymentEntity != null && paymentEntity.has("currency")) {
            return paymentEntity.optString("currency", "");
        }
        if (orderEntity != null && orderEntity.has("currency")) {
            return orderEntity.optString("currency", "");
        }
        return "";
    }

    private String resolveFailureReason(JSONObject paymentEntity) {
        if (paymentEntity == null) {
            return "Payment failed";
        }
        String description = paymentEntity.optString("error_description", "");
        if (!description.isBlank()) {
            return description;
        }
        String reason = paymentEntity.optString("error_reason", "");
        return reason.isBlank() ? "Payment failed" : reason;
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String trimmed = note.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private User resolveAuthenticatedUser(String identifier, Role expectedRole) {
        if (identifier == null || identifier.isBlank()) {
            throw new PaymentForbiddenException("Authenticated user identity is required");
        }
        User user = userRepository.findByEmail(identifier)
                .or(() -> userRepository.findByMobileNumber(identifier))
                .orElseThrow(() -> new PaymentForbiddenException("Authenticated user not found"));

        if (user.getRole() != expectedRole) {
            throw new PaymentForbiddenException("User role " + user.getRole() + " is not permitted for this operation");
        }
        return user;
    }

    private User resolvePatientByQrToken(String qrToken) {
        if (qrToken == null || qrToken.isBlank()) {
            throw new IllegalArgumentException("Patient QR token is required");
        }
        User patient = userRepository.findByQrToken(qrToken.trim())
                .orElseThrow(() -> new PaymentResourceNotFoundException("Patient not found for QR token"));

        if (patient.getRole() != Role.PATIENT) {
            throw new IllegalArgumentException("Scanned QR code does not belong to a patient");
        }
        return patient;
    }
}
