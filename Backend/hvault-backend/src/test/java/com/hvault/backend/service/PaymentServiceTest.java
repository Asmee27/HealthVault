package com.hvault.backend.service;

import com.hvault.backend.dto.CreatePaymentRequestDto;
import com.hvault.backend.dto.PaymentResponseDto;
import com.hvault.backend.dto.RazorpayOrderResponseDto;
import com.hvault.backend.dto.VerifyPaymentRequestDto;
import com.hvault.backend.entity.ConsultationPayment;
import com.hvault.backend.entity.PaymentStatus;
import com.hvault.backend.entity.PushSubscription;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private ConsultationPaymentRepository paymentRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private RazorpayGateway razorpayGateway;

    @Mock
    private PushSubscriptionRepository pushSubscriptionRepository;

    @Mock
    private WebPushService webPushService;

    private PaymentService paymentService;

    private User doctor1;
    private User doctor2;
    private User patient1;
    private User patient2;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(
                paymentRepository,
                userRepository,
                razorpayGateway,
                pushSubscriptionRepository,
                webPushService
        );

        doctor1 = User.builder()
                .id(10L)
                .fullName("Dr. Meera Nair")
                .email("meera@hvault.test")
                .mobileNumber("9000000001")
                .password("hashed-secret")
                .role(Role.DOCTOR)
                .qrToken("doc-qr-10")
                .build();

        doctor2 = User.builder()
                .id(11L)
                .fullName("Dr. Rohan Mehta")
                .email("rohan@hvault.test")
                .mobileNumber("9000000002")
                .password("hashed-secret")
                .role(Role.DOCTOR)
                .qrToken("doc-qr-11")
                .build();

        patient1 = User.builder()
                .id(20L)
                .fullName("Aarav Kulkarni")
                .email("aarav@hvault.test")
                .mobileNumber("9000000003")
                .password("hashed-secret")
                .role(Role.PATIENT)
                .qrToken("patient-qr-20")
                .build();

        patient2 = User.builder()
                .id(21L)
                .fullName("Neha Joshi")
                .email("neha@hvault.test")
                .mobileNumber("9000000004")
                .password("hashed-secret")
                .role(Role.PATIENT)
                .qrToken("patient-qr-21")
                .build();
    }

    @Test
    void createPaymentRequestConvertsRupeesToPaiseAndNotifiesPatient() {
        when(userRepository.findByEmail("meera@hvault.test")).thenReturn(Optional.of(doctor1));
        when(userRepository.findByQrToken("patient-qr-20")).thenReturn(Optional.of(patient1));
        when(paymentRepository.save(any(ConsultationPayment.class))).thenAnswer(inv -> {
            ConsultationPayment p = inv.getArgument(0);
            p.setId(101L);
            p.setCreatedAt(LocalDateTime.now());
            p.setUpdatedAt(LocalDateTime.now());
            return p;
        });
        PushSubscription sub = PushSubscription.builder()
                .patient(patient1)
                .endpoint("https://push.example/1")
                .p256dh("p256dh")
                .auth("auth")
                .build();
        when(pushSubscriptionRepository.findByPatient(patient1)).thenReturn(Optional.of(sub));

        CreatePaymentRequestDto dto = new CreatePaymentRequestDto(
                "patient-qr-20",
                new BigDecimal("499.50"),
                "  Follow-up consultation  "
        );

        PaymentResponseDto response = paymentService.createPaymentRequest("meera@hvault.test", dto);

        assertEquals(101L, response.getId());
        assertEquals(49950L, response.getAmountPaise());
        assertEquals(new BigDecimal("499.50"), response.getAmountRupees());
        assertEquals("Follow-up consultation", response.getConsultationNote());
        assertEquals(PaymentStatus.REQUESTED, response.getStatus());

        verify(webPushService).sendNotification(eq("https://push.example/1"), eq("p256dh"), eq("auth"), anyString());
    }

    @Test
    void amountValidationRejectsNonPositiveOrSubPaiseAmounts() {
        assertEquals(50000L, paymentService.convertRupeesToPaise(new BigDecimal("500")));
        assertEquals(1L, paymentService.convertRupeesToPaise(new BigDecimal("0.01")));

        assertThrows(IllegalArgumentException.class, () -> paymentService.convertRupeesToPaise(null));
        assertThrows(IllegalArgumentException.class, () -> paymentService.convertRupeesToPaise(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> paymentService.convertRupeesToPaise(new BigDecimal("-10.00")));
        assertThrows(IllegalArgumentException.class, () -> paymentService.convertRupeesToPaise(new BigDecimal("10.125")));
    }

    @Test
    void createPaymentRequestRejectsInvalidRolesAndMissingQr() {
        when(userRepository.findByEmail("aarav@hvault.test")).thenReturn(Optional.of(patient1));
        CreatePaymentRequestDto dto = new CreatePaymentRequestDto("patient-qr-20", new BigDecimal("100"), null);
        assertThrows(PaymentForbiddenException.class,
                () -> paymentService.createPaymentRequest("aarav@hvault.test", dto));

        when(userRepository.findByEmail("meera@hvault.test")).thenReturn(Optional.of(doctor1));
        when(userRepository.findByQrToken("doc-qr-11")).thenReturn(Optional.of(doctor2));
        CreatePaymentRequestDto doctorQrDto = new CreatePaymentRequestDto("doc-qr-11", new BigDecimal("100"), null);
        assertThrows(IllegalArgumentException.class,
                () -> paymentService.createPaymentRequest("meera@hvault.test", doctorQrDto));

        when(userRepository.findByQrToken("missing-qr")).thenReturn(Optional.empty());
        CreatePaymentRequestDto missingQrDto = new CreatePaymentRequestDto("missing-qr", new BigDecimal("100"), null);
        assertThrows(PaymentResourceNotFoundException.class,
                () -> paymentService.createPaymentRequest("meera@hvault.test", missingQrDto));
    }

    @Test
    void doctorHistoryIsIsolatedAndPatientHistoryCoversAllDoctors() {
        ConsultationPayment payment1 = ConsultationPayment.builder()
                .id(1L).doctor(doctor1).patient(patient1).amountPaise(50000L).currency("INR")
                .status(PaymentStatus.REQUESTED).createdAt(LocalDateTime.now()).build();
        ConsultationPayment payment2 = ConsultationPayment.builder()
                .id(2L).doctor(doctor2).patient(patient1).amountPaise(80000L).currency("INR")
                .status(PaymentStatus.PAID).createdAt(LocalDateTime.now().minusDays(1)).build();

        when(userRepository.findByEmail("meera@hvault.test")).thenReturn(Optional.of(doctor1));
        when(userRepository.findByQrToken("patient-qr-20")).thenReturn(Optional.of(patient1));
        when(paymentRepository.findByDoctorIdAndPatientIdOrderByCreatedAtDesc(10L, 20L))
                .thenReturn(List.of(payment1));

        List<PaymentResponseDto> docHistory =
                paymentService.getDoctorPatientHistory("meera@hvault.test", "patient-qr-20");
        assertEquals(1, docHistory.size());
        assertEquals(10L, docHistory.get(0).getDoctorId());

        when(userRepository.findByEmail("aarav@hvault.test")).thenReturn(Optional.of(patient1));
        when(paymentRepository.findByPatientIdOrderByCreatedAtDesc(20L))
                .thenReturn(List.of(payment1, payment2));

        List<PaymentResponseDto> patientHistory = paymentService.getPatientHistory("aarav@hvault.test");
        assertEquals(2, patientHistory.size());
    }

    @Test
    void cancelEnforcesDoctorOwnershipAndUnpaidStatus() {
        ConsultationPayment doc1Payment = ConsultationPayment.builder()
                .id(77L)
                .doctor(doctor1)
                .patient(patient1)
                .amountPaise(30000L)
                .currency("INR")
                .status(PaymentStatus.REQUESTED)
                .createdAt(LocalDateTime.now())
                .build();

        when(userRepository.findByEmail("rohan@hvault.test")).thenReturn(Optional.of(doctor2));
        when(paymentRepository.findById(77L)).thenReturn(Optional.of(doc1Payment));
        assertThrows(PaymentForbiddenException.class,
                () -> paymentService.cancelPaymentRequest("rohan@hvault.test", 77L));

        when(userRepository.findByEmail("meera@hvault.test")).thenReturn(Optional.of(doctor1));
        doc1Payment.setStatus(PaymentStatus.PAID);
        assertThrows(PaymentConflictException.class,
                () -> paymentService.cancelPaymentRequest("meera@hvault.test", 77L));

        doc1Payment.setStatus(PaymentStatus.REQUESTED);
        when(paymentRepository.save(any(ConsultationPayment.class))).thenAnswer(inv -> inv.getArgument(0));
        PaymentResponseDto cancelled = paymentService.cancelPaymentRequest("meera@hvault.test", 77L);
        assertEquals(PaymentStatus.CANCELLED, cancelled.getStatus());
    }

    @Test
    void createOrderEnforcesOwnershipAndReusesValidExistingOrder() {
        ConsultationPayment payment = ConsultationPayment.builder()
                .id(200L)
                .doctor(doctor1)
                .patient(patient1)
                .amountPaise(50000L)
                .currency("INR")
                .consultationNote("Skin checkup")
                .status(PaymentStatus.REQUESTED)
                .createdAt(LocalDateTime.now())
                .build();

        when(userRepository.findByEmail("neha@hvault.test")).thenReturn(Optional.of(patient2));
        when(paymentRepository.findById(200L)).thenReturn(Optional.of(payment));
        assertThrows(PaymentForbiddenException.class,
                () -> paymentService.createOrder("neha@hvault.test", 200L));

        when(userRepository.findByEmail("aarav@hvault.test")).thenReturn(Optional.of(patient1));
        when(razorpayGateway.createOrder(50000L, "INR", "hv_pay_200"))
                .thenReturn(new RazorpayOrderInfo("order_abc123", 50000L, "INR", "created"));
        when(razorpayGateway.getPublicKeyId()).thenReturn("rzp_test_public");
        when(paymentRepository.save(any(ConsultationPayment.class))).thenAnswer(inv -> inv.getArgument(0));

        RazorpayOrderResponseDto firstOrder = paymentService.createOrder("aarav@hvault.test", 200L);
        assertEquals("order_abc123", firstOrder.getOrderId());
        assertEquals(50000L, firstOrder.getAmount());
        assertEquals("rzp_test_public", firstOrder.getKeyId());
        assertEquals(PaymentStatus.ORDER_CREATED, firstOrder.getStatus());

        // Second call reuses valid existing order without calling createOrder again.
        when(razorpayGateway.fetchOrder("order_abc123"))
                .thenReturn(new RazorpayOrderInfo("order_abc123", 50000L, "INR", "attempted"));

        RazorpayOrderResponseDto reusedOrder = paymentService.createOrder("aarav@hvault.test", 200L);
        assertEquals("order_abc123", reusedOrder.getOrderId());
        verify(razorpayGateway, times(1)).createOrder(anyLong(), anyString(), anyString());
    }

    @Test
    void verifyPaymentValidatesSignatureAmountStatusAndIsIdempotent() {
        ConsultationPayment payment = ConsultationPayment.builder()
                .id(300L)
                .doctor(doctor1)
                .patient(patient1)
                .amountPaise(50000L)
                .currency("INR")
                .status(PaymentStatus.ORDER_CREATED)
                .razorpayOrderId("order_300")
                .createdAt(LocalDateTime.now())
                .build();

        when(userRepository.findByEmail("aarav@hvault.test")).thenReturn(Optional.of(patient1));
        when(paymentRepository.findById(300L)).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(ConsultationPayment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(pushSubscriptionRepository.findByPatient(patient1)).thenReturn(Optional.empty());

        VerifyPaymentRequestDto verifyDto = new VerifyPaymentRequestDto(
                300L, "order_300", "pay_300", "sig_valid"
        );

        // Invalid signature marks FAILED and throws PaymentVerificationException.
        when(razorpayGateway.verifyPaymentSignature("order_300", "pay_300", "sig_valid")).thenReturn(false);
        assertThrows(PaymentVerificationException.class,
                () -> paymentService.verifyPayment("aarav@hvault.test", verifyDto));
        assertEquals(PaymentStatus.FAILED, payment.getStatus());

        // Mismatched amount marks FAILED and throws PaymentVerificationException.
        when(razorpayGateway.verifyPaymentSignature("order_300", "pay_300", "sig_valid")).thenReturn(true);
        when(razorpayGateway.fetchPayment("pay_300"))
                .thenReturn(new RazorpayPaymentInfo("pay_300", "order_300", 10000L, "INR", "captured"));
        assertThrows(PaymentVerificationException.class,
                () -> paymentService.verifyPayment("aarav@hvault.test", verifyDto));
        assertEquals(PaymentStatus.FAILED, payment.getStatus());

        // Matching signature, order, amount, currency, and captured status marks PAID.
        when(razorpayGateway.fetchPayment("pay_300"))
                .thenReturn(new RazorpayPaymentInfo("pay_300", "order_300", 50000L, "INR", "captured"));
        PaymentResponseDto paid = paymentService.verifyPayment("aarav@hvault.test", verifyDto);
        assertEquals(PaymentStatus.PAID, paid.getStatus());
        assertEquals("pay_300", paid.getRazorpayPaymentId());
        assertNotNull(paid.getPaidAt());

        // Idempotent repeat verification succeeds without calling fetchPayment again.
        PaymentResponseDto idempotent = paymentService.verifyPayment("aarav@hvault.test", verifyDto);
        assertEquals(PaymentStatus.PAID, idempotent.getStatus());
        verify(razorpayGateway, times(2)).fetchPayment("pay_300");

        // Different paymentId on already PAID record is rejected.
        VerifyPaymentRequestDto conflictingDto = new VerifyPaymentRequestDto(
                300L, "order_300", "pay_other", "sig_valid"
        );
        assertThrows(PaymentConflictException.class,
                () -> paymentService.verifyPayment("aarav@hvault.test", conflictingDto));
    }

    @Test
    void webhookHandlesCapturedDuplicateAndNeverOverwritesPaidWithFailed() {
        ConsultationPayment payment = ConsultationPayment.builder()
                .id(400L)
                .doctor(doctor1)
                .patient(patient1)
                .amountPaise(60000L)
                .currency("INR")
                .status(PaymentStatus.ORDER_CREATED)
                .razorpayOrderId("order_400")
                .createdAt(LocalDateTime.now())
                .build();

        String capturedPayload = """
                {
                  "event": "payment.captured",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_400",
                        "order_id": "order_400",
                        "amount": 60000,
                        "currency": "INR",
                        "status": "captured"
                      }
                    }
                  }
                }
                """;

        String failedPayload = """
                {
                  "event": "payment.failed",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_400_fail",
                        "order_id": "order_400",
                        "amount": 60000,
                        "currency": "INR",
                        "status": "failed",
                        "error_description": "Bank declined"
                      }
                    }
                  }
                }
                """;

        when(razorpayGateway.verifyWebhookSignature(anyString(), eq("bad_sig"))).thenReturn(false);
        assertThrows(PaymentVerificationException.class,
                () -> paymentService.handleWebhook(capturedPayload, "bad_sig"));

        when(razorpayGateway.verifyWebhookSignature(anyString(), eq("good_sig"))).thenReturn(true);
        when(paymentRepository.findByRazorpayOrderId("order_400")).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(ConsultationPayment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(pushSubscriptionRepository.findByPatient(patient1)).thenReturn(Optional.empty());

        Map<String, String> first = paymentService.handleWebhook(capturedPayload, "good_sig");
        assertEquals("processed", first.get("status"));
        assertEquals(PaymentStatus.PAID, payment.getStatus());

        // Duplicate captured webhook is ignored safely.
        Map<String, String> duplicate = paymentService.handleWebhook(capturedPayload, "good_sig");
        assertEquals("already_paid", duplicate.get("status"));
        verify(paymentRepository, times(1)).save(any());

        // Failed event cannot overwrite PAID status.
        Map<String, String> lateFailure = paymentService.handleWebhook(failedPayload, "good_sig");
        assertEquals("already_paid", lateFailure.get("status"));
        assertEquals(PaymentStatus.PAID, payment.getStatus());
        verify(paymentRepository, times(1)).save(any());
    }
}
