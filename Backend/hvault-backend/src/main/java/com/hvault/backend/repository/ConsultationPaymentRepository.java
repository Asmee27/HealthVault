package com.hvault.backend.repository;

import com.hvault.backend.entity.ConsultationPayment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * Repository for post-consultation Razorpay payment requests and history queries.
 */
public interface ConsultationPaymentRepository extends JpaRepository<ConsultationPayment, Long> {

    /**
     * Payment history scoped strictly to transactions between one doctor and one patient.
     */
    List<ConsultationPayment> findByDoctorIdAndPatientIdOrderByCreatedAtDesc(Long doctorId, Long patientId);

    /**
     * Payment history for a patient across all doctors.
     */
    List<ConsultationPayment> findByPatientIdOrderByCreatedAtDesc(Long patientId);

    Optional<ConsultationPayment> findByRazorpayOrderId(String razorpayOrderId);

    Optional<ConsultationPayment> findByIdAndPatientId(Long id, Long patientId);

    Optional<ConsultationPayment> findByIdAndDoctorId(Long id, Long doctorId);
}
