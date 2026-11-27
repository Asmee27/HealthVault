package com.hvault.backend.repository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class ConsultationPaymentRepositoryTest {

    @Autowired
    private ConsultationPaymentRepository paymentRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void consultationPaymentsTableIndexesAndQueriesExist() {
        Integer tableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'consultation_payments'",
                Integer.class
        );
        assertTrue(tableCount != null && tableCount == 1, "consultation_payments table should exist");

        List<String> indexNames = jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'consultation_payments'",
                String.class
        );
        assertTrue(indexNames.contains("idx_consultation_payments_doctor_patient_created"));
        assertTrue(indexNames.contains("idx_consultation_payments_patient_created"));
        assertTrue(indexNames.contains("idx_consultation_payments_status"));
        assertTrue(indexNames.contains("uk_consultation_payments_razorpay_order_id"));
        assertTrue(indexNames.contains("uk_consultation_payments_razorpay_payment_id"));

        // Verify derived queries execute cleanly without modifying any data.
        assertTrue(paymentRepository.findByDoctorIdAndPatientIdOrderByCreatedAtDesc(-1L, -1L).isEmpty());
        assertTrue(paymentRepository.findByPatientIdOrderByCreatedAtDesc(-1L).isEmpty());
    }
}
