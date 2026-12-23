
package com.clearsettle;

import com.clearsettle.entity.ComplianceAssessment;
import com.clearsettle.entity.ComplianceReviewStatus;
import com.clearsettle.entity.RiskLevel;
import com.clearsettle.entity.Transaction;
import com.clearsettle.entity.TransactionStatus;
import com.clearsettle.entity.TransactionType;
import com.clearsettle.entity.User;

import com.clearsettle.repository.ComplianceAssessmentRepository;
import com.clearsettle.repository.TransactionRepository;
import com.clearsettle.repository.UserRepository;
import com.clearsettle.service.ComplianceScoringService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class ComplianceScoringServiceTest {

    @Autowired
    private ComplianceScoringService complianceScoringService;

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
    void setUp() {

        transactionTemplate =
                new TransactionTemplate(transactionManager);

        testData = transactionTemplate.execute(status -> {

            String suffix = UUID.randomUUID().toString();

            User sender = userRepository.saveAndFlush(
                    User.create(
                            "compliance-sender-" + suffix
                                    + "@clearsettle.test",
                            "test-password-hash"
                    )
            );

            User receiver = userRepository.saveAndFlush(
                    User.create(
                            "compliance-receiver-" + suffix
                                    + "@clearsettle.test",
                            "test-password-hash"
                    )
            );

            return new TestData(
                    sender.getId(),
                    receiver.getId(),
                    new ArrayList<>()
            );
        });

        assertNotNull(testData);
    }

    @Test
    void firstPaymentOf5000GetsLowRiskScore20() {

        Transaction transaction =
                createPayment("5000.0000");

        ComplianceAssessment assessment =
                complianceScoringService.assessTransaction(
                        transaction.getId()
                );

        assertEquals(20, assessment.getRiskScore());
        assertEquals(RiskLevel.LOW, assessment.getRiskLevel());

        assertTrue(
                assessment.getReasons().contains(
                        "First completed payment by sender"
                )
        );
    }

    @Test
    void firstPaymentOf12000GetsMediumRiskScore35() {

        Transaction transaction =
                createPayment("12000.0000");

        ComplianceAssessment assessment =
                complianceScoringService.assessTransaction(
                        transaction.getId()
                );

        assertEquals(35, assessment.getRiskScore());
        assertEquals(RiskLevel.MEDIUM, assessment.getRiskLevel());

        assertTrue(
                assessment.getReasons().contains(
                        "Elevated transaction amount"
                )
        );
    }

    @Test
    void firstPaymentOf30000GetsMediumRiskScore50() {

        Transaction transaction =
                createPayment("30000.0000");

        ComplianceAssessment assessment =
                complianceScoringService.assessTransaction(
                        transaction.getId()
                );

        assertEquals(50, assessment.getRiskScore());
        assertEquals(RiskLevel.MEDIUM, assessment.getRiskLevel());

        assertTrue(
                assessment.getReasons().contains(
                        "High transaction amount"
                )
        );
    }

    @Test
    void sixPaymentsWithinTenMinutesTriggerFrequencyRule() {

        Transaction lastTransaction = null;

        // Create six completed payments from the same sender.
        for (int i = 0; i < 6; i++) {

            lastTransaction = createPayment("1000.0000");
        }

        assertNotNull(lastTransaction);

        ComplianceAssessment assessment =
                complianceScoringService.assessTransaction(
                        lastTransaction.getId()
                );

        // Not the first payment: 0 points.
        // Frequency rule: 25 points.
        assertEquals(25, assessment.getRiskScore());
        assertEquals(RiskLevel.LOW, assessment.getRiskLevel());

        assertTrue(
                assessment.getReasons().contains(
                        "More than 5 completed payments within 10 minutes"
                )
        );
    }

    @Test
    void repeatedAssessmentReturnsExistingAssessment() {

        Transaction transaction =
                createPayment("12000.0000");

        ComplianceAssessment first =
                complianceScoringService.assessTransaction(
                        transaction.getId()
                );

        ComplianceAssessment second =
                complianceScoringService.assessTransaction(
                        transaction.getId()
                );

        assertEquals(first.getId(), second.getId());

        assertEquals(
                1,
                assessmentRepository
                        .findByTransaction_IdOrderByAssessedAtDesc(
                                transaction.getId()
                        )
                        .size()
        );
    }

    @Test
    void refundTransactionCannotBeAssessed() {

        Transaction original =
                createPayment("5000.0000");

        Transaction refund = transactionTemplate.execute(status -> {

            Transaction savedOriginal =
                    transactionRepository.findById(
                            original.getId()
                    ).orElseThrow();

            Transaction refundTransaction = new Transaction(
                    savedOriginal.getReceiver(),
                    savedOriginal.getSender(),
                    savedOriginal.getAmount(),
                    savedOriginal.getCurrency(),
                    savedOriginal,
                    "Compliance test refund",
                    "refund-" + UUID.randomUUID(),
                    UUID.randomUUID().toString().replace("-", "")
            );

            Transaction savedRefund =
                    transactionRepository.saveAndFlush(
                            refundTransaction
                    );

            testData.transactionIds().add(savedRefund.getId());

            return savedRefund;
        });

        assertNotNull(refund);

        assertThrows(
                IllegalArgumentException.class,
                () -> complianceScoringService.assessTransaction(
                        refund.getId()
                )
        );

        assertTrue(
                assessmentRepository
                        .findByTransaction_IdOrderByAssessedAtDesc(
                                refund.getId()
                        )
                        .isEmpty()
        );
    }

    @Test
    void initiatedPaymentCannotBeAssessed() {

        Transaction transaction =
                transactionTemplate.execute(status -> {

                    Transaction initiated = new Transaction(
                            userRepository.getReferenceById(
                                    testData.senderId()
                            ),
                            userRepository.getReferenceById(
                                    testData.receiverId()
                            ),
                            new BigDecimal("5000.0000"),
                            "INR",
                            TransactionStatus.INITIATED,
                            "initiated-" + UUID.randomUUID(),
                            UUID.randomUUID().toString().replace("-", "")
                    );

                    Transaction saved =
                            transactionRepository.saveAndFlush(initiated);

                    testData.transactionIds().add(saved.getId());

                    return saved;
                });

        assertNotNull(transaction);

        assertThrows(
                IllegalArgumentException.class,
                () -> complianceScoringService.assessTransaction(
                        transaction.getId()
                )
        );
    }

    @Test
    void nonexistentTransactionCannotBeAssessed() {

        UUID nonexistentId = UUID.randomUUID();

        assertThrows(
                IllegalArgumentException.class,
                () -> complianceScoringService.assessTransaction(
                        nonexistentId
                )
        );
    }

    private Transaction createPayment(String amount) {

        return transactionTemplate.execute(status -> {

            Transaction payment = new Transaction(
                    userRepository.getReferenceById(
                            testData.senderId()
                    ),
                    userRepository.getReferenceById(
                            testData.receiverId()
                    ),
                    new BigDecimal(amount),
                    "INR",
                    TransactionStatus.COMPLETED,
                    "payment-" + UUID.randomUUID(),
                    UUID.randomUUID().toString().replace("-", "")
            );

            Transaction saved =
                    transactionRepository.saveAndFlush(payment);

            testData.transactionIds().add(saved.getId());

            return saved;
        });
    }

    @AfterEach
    void cleanUpTestData() {

        if (testData == null) {
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {

            // Delete assessments before their transactions.
            for (UUID transactionId : testData.transactionIds()) {

                List<ComplianceAssessment> assessments =
                        assessmentRepository
                                .findByTransaction_IdOrderByAssessedAtDesc(
                                        transactionId
                                );

                assessmentRepository.deleteAll(assessments);
            }

            assessmentRepository.flush();

            // Delete transactions before users.
            List<UUID> transactionIds =
                    new ArrayList<>(testData.transactionIds());

            for (int i = transactionIds.size() - 1; i >= 0; i--) {

                transactionRepository.deleteById(
                        transactionIds.get(i)
                );
            }

            transactionRepository.flush();

            userRepository.deleteById(testData.senderId());
            userRepository.deleteById(testData.receiverId());

            userRepository.flush();
        });
    }

    private record TestData(
            UUID senderId,
            UUID receiverId,
            List<UUID> transactionIds
    ) {
    }
}
