
package com.clearsettle;

import com.clearsettle.entity.ComplianceAssessment;
import com.clearsettle.entity.ComplianceReviewStatus;
import com.clearsettle.entity.RiskLevel;
import com.clearsettle.entity.Role;
import com.clearsettle.entity.Transaction;
import com.clearsettle.entity.User;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;

import com.clearsettle.repository.ComplianceAssessmentRepository;
import com.clearsettle.repository.TransactionRepository;
import com.clearsettle.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ComplianceReviewIntegrationTest {

    private static final String BASE_URL =
            "/api/v1/compliance";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ComplianceAssessmentRepository assessmentRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;

    private TestData testData;

    @BeforeEach
    @SuppressWarnings("unused")
    void setUp() {

        transactionTemplate =
                new TransactionTemplate(transactionManager);

        testData = transactionTemplate.execute(status -> {

            String suffix = UUID.randomUUID().toString();

            User sender = userRepository.saveAndFlush(
                    User.create(
                            "review-sender-" + suffix
                                    + "@clearsettle.test",
                            "test-password-hash"
                    )
            );

            User receiver = userRepository.saveAndFlush(
                    User.create(
                            "review-receiver-" + suffix
                                    + "@clearsettle.test",
                            "test-password-hash"
                    )
            );

            User officer = User.create(
                    "review-officer-" + suffix
                            + "@clearsettle.test",
                    "test-password-hash"
            );

            officer.changeRole(Role.ROLE_COMPLIANCE_OFFICER);

            officer = userRepository.saveAndFlush(officer);

            User normalUser = userRepository.saveAndFlush(
                    User.create(
                            "review-user-" + suffix
                                    + "@clearsettle.test",
                            "test-password-hash"
                    )
            );

            Transaction transaction = new Transaction(
                    sender,
                    receiver,
                    new BigDecimal("15000.0000"),
                    "INR",
                    com.clearsettle.entity.TransactionStatus.COMPLETED,
                    "review-" + suffix,
                    UUID.randomUUID().toString().replace("-", "")
            );

            transaction = transactionRepository.saveAndFlush(
                    transaction
            );

            ComplianceAssessment assessment =
                    ComplianceAssessment.create(
                            transaction,
                            65,
                            RiskLevel.MEDIUM,
                            "Elevated transaction amount"
                    );

            assessment = assessmentRepository.saveAndFlush(
                    assessment
            );

            return new TestData(
                    sender.getId(),
                    receiver.getId(),
                    officer.getId(),
                    normalUser.getId(),
                    transaction.getId(),
                    assessment.getId(),
                    officer.getEmail(),
                    normalUser.getEmail()
            );
        });

        assertNotNull(testData);
    }

    @Test
    void complianceOfficerCanRetrieveAssessment()
            throws Exception {

            mockMvc.perform(
                get(BASE_URL + "/"
                        + testData.assessmentId())
                            .with(officer())
        )
                .andDo(print())
                .andExpect(status().isOk())
            .andExpect(jsonPath("$.assessmentId")
                    .value(testData.assessmentId().toString()))
            .andExpect(jsonPath("$.transactionId")
                    .value(testData.transactionId().toString()))
            .andExpect(jsonPath("$.riskScore").value(65));
    }

    @Test
    void complianceOfficerCanApproveAssessment()
            throws Exception {

        mockMvc.perform(
                patch(BASE_URL + "/" + testData.assessmentId()
                        + "/review")
                        .with(officer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "decision": "APPROVED",
                                    "notes": "Transaction verified successfully"
                                }
                                """)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus")
                        .value("APPROVED"))
                .andExpect(jsonPath("$.reviewNotes")
                        .value("Transaction verified successfully"))
                .andExpect(jsonPath("$.reviewerEmail")
                        .value(testData.officerEmail()))
                .andExpect(jsonPath("$.reviewedAt").isNotEmpty());

        ComplianceAssessment saved =
                assessmentRepository.findById(
                        testData.assessmentId()
                ).orElseThrow();

        assertEquals(
                ComplianceReviewStatus.APPROVED,
                saved.getReviewStatus()
        );

        assertEquals(
                testData.officerId(),
                saved.getReviewedBy().getId()
        );
    }

    @Test
    void complianceOfficerCanRejectAssessment()
            throws Exception {

        mockMvc.perform(
                patch(BASE_URL + "/" + testData.assessmentId()
                        + "/review")
                        .with(officer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "decision": "REJECTED",
                                    "notes": "Suspicious transaction activity"
                                }
                                """)
        )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus")
                        .value("REJECTED"))
                .andExpect(jsonPath("$.reviewNotes")
                        .value("Suspicious transaction activity"))
                .andExpect(jsonPath("$.reviewerEmail")
                        .value(testData.officerEmail()));

        ComplianceAssessment saved =
                assessmentRepository.findById(
                        testData.assessmentId()
                ).orElseThrow();

        assertEquals(
                ComplianceReviewStatus.REJECTED,
                saved.getReviewStatus()
        );
    }

    @Test
    void duplicateReviewReturnsConflict()
            throws Exception {

        String url = BASE_URL + "/"
                + testData.assessmentId() + "/review";

        mockMvc.perform(
                patch(url)
                        .with(officer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "decision": "APPROVED",
                                    "notes": "First review"
                                }
                                """)
        )
                .andExpect(status().isOk());

        mockMvc.perform(
                patch(url)
                        .with(officer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "decision": "REJECTED",
                                    "notes": "Second review"
                                }
                                """)
        )
                .andExpect(status().isConflict());

        ComplianceAssessment saved =
                assessmentRepository.findById(
                        testData.assessmentId()
                ).orElseThrow();

        assertEquals(
                ComplianceReviewStatus.APPROVED,
                saved.getReviewStatus()
        );

        assertEquals("First review", saved.getReviewNotes());
    }

    @Test
    void nonexistentAssessmentReturnsNotFound()
            throws Exception {

        UUID nonexistentId = UUID.randomUUID();

        mockMvc.perform(
                patch(BASE_URL + "/" + nonexistentId + "/review")
                        .with(officer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "decision": "APPROVED",
                                    "notes": "Test review"
                                }
                                """)
        )
                .andExpect(status().isNotFound());
    }

    @Test
    void normalUserCannotAccessComplianceReview()
            throws Exception {

        mockMvc.perform(
                patch(BASE_URL + "/" + testData.assessmentId()
                        + "/review")
                        .with(normalUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "decision": "APPROVED",
                                    "notes": "Unauthorized attempt"
                                }
                                """)
        )
                .andExpect(status().isForbidden());

        ComplianceAssessment saved =
                assessmentRepository.findById(
                        testData.assessmentId()
                ).orElseThrow();

        assertEquals(
                ComplianceReviewStatus.PENDING,
                saved.getReviewStatus()
        );
    }

    @Test
    void unauthenticatedUserCannotReviewAssessment()
            throws Exception {

        mockMvc.perform(
                patch(BASE_URL + "/" + testData.assessmentId()
                        + "/review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "decision": "APPROVED",
                                    "notes": "Unauthenticated attempt"
                                }
                                """)
        )
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unauthenticatedUserCannotRetrieveAssessment()
            throws Exception {

        mockMvc.perform(
                get(BASE_URL + "/" + testData.assessmentId())
        )
                .andExpect(status().isUnauthorized());
    }

    private SecurityMockMvcRequestPostProcessors.UserRequestPostProcessor
    officer() {

        return SecurityMockMvcRequestPostProcessors
                .user(testData.officerEmail())
                .roles("COMPLIANCE_OFFICER");
    }

    private SecurityMockMvcRequestPostProcessors.UserRequestPostProcessor
    normalUser() {

        return SecurityMockMvcRequestPostProcessors
                .user(testData.normalUserEmail())
                .roles("USER");
    }

    @AfterEach
    public void cleanUpTestData() {

        if (testData == null) {
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {

            assessmentRepository.deleteById(
                    testData.assessmentId()
            );

            assessmentRepository.flush();

            transactionRepository.deleteById(
                    testData.transactionId()
            );

            transactionRepository.flush();

            userRepository.deleteById(testData.officerId());
            userRepository.deleteById(testData.normalUserId());
            userRepository.deleteById(testData.senderId());
            userRepository.deleteById(testData.receiverId());

            userRepository.flush();
        });

        testData = null;
    }

    private record TestData(
            UUID senderId,
            UUID receiverId,
            UUID officerId,
            UUID normalUserId,
            UUID transactionId,
            UUID assessmentId,
            String officerEmail,
            String normalUserEmail
    ) {
    }
}
