
package com.clearsettle.service;

import com.clearsettle.entity.ComplianceAssessment;
import com.clearsettle.event.ComplianceAssessmentCreatedEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.clearsettle.entity.RiskLevel;
import com.clearsettle.entity.Transaction;
import com.clearsettle.entity.TransactionStatus;
import com.clearsettle.entity.TransactionType;

import com.clearsettle.repository.ComplianceAssessmentRepository;
import com.clearsettle.repository.TransactionRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class ComplianceScoringService {

    private static final BigDecimal HIGH_AMOUNT =
            new BigDecimal("25000");

    private static final BigDecimal MEDIUM_AMOUNT =
            new BigDecimal("10000");

    private static final int HIGH_AMOUNT_POINTS = 30;
    private static final int MEDIUM_AMOUNT_POINTS = 15;

    private static final int NEW_CUSTOMER_POINTS = 20;
    private static final int HIGH_FREQUENCY_POINTS = 25;

    private static final int MAX_SCORE = 100;

    private static final int FREQUENCY_THRESHOLD = 5;

    private static final Duration FREQUENCY_WINDOW =
            Duration.ofMinutes(10);

    private final TransactionRepository transactionRepository;
    private final ComplianceAssessmentRepository assessmentRepository;
    private final ApplicationEventPublisher eventPublisher;

    public ComplianceScoringService(
        TransactionRepository transactionRepository,
        ComplianceAssessmentRepository assessmentRepository,
        ApplicationEventPublisher eventPublisher
        ) {
                this.transactionRepository = transactionRepository;
                this.assessmentRepository = assessmentRepository;
                this.eventPublisher = eventPublisher;
        }

    @Transactional
    public ComplianceAssessment assessTransaction(UUID transactionId) {

        // 1. Retrieve transaction and its parties.
        Transaction transaction = transactionRepository
                .findWithPartiesById(transactionId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Transaction not found: " + transactionId
                        )
                );

        // 2. Only assess completed payments.
        if (transaction.getStatus() != TransactionStatus.COMPLETED
                || transaction.getTransactionType() != TransactionType.PAYMENT) {

            throw new IllegalArgumentException(
                    "Only completed payment transactions can be assessed"
            );
        }

        // 3. Avoid creating duplicate assessments on repeated requests.
        List<ComplianceAssessment> existingAssessments =
                assessmentRepository
                        .findByTransaction_IdOrderByAssessedAtDesc(
                                transactionId
                        );

        if (!existingAssessments.isEmpty()) {
            return existingAssessments.get(0);
        }

        UUID senderId = transaction.getSender().getId();

        int score = 0;

        List<String> reasons = new ArrayList<>();

        // 4. Amount-based risk scoring.
        if ("INR".equalsIgnoreCase(transaction.getCurrency())) {

            BigDecimal amount = transaction.getAmount();

            if (amount.compareTo(HIGH_AMOUNT) >= 0) {

                score += HIGH_AMOUNT_POINTS;

                reasons.add(
                        "High transaction amount (>= INR 25,000): +30"
                );

            } else if (amount.compareTo(MEDIUM_AMOUNT) >= 0) {

                score += MEDIUM_AMOUNT_POINTS;

                reasons.add(
                        "Elevated transaction amount (>= INR 10,000): +15"
                );
            }
        }

        // 5. New customer / first completed payment indicator.
        long previousPayments =
                transactionRepository.countPreviousTransactions(
                        senderId,
                        TransactionType.PAYMENT,
                        TransactionStatus.COMPLETED,
                        transaction.getCreatedAt()
                );

        if (previousPayments == 0) {

            score += NEW_CUSTOMER_POINTS;

            reasons.add(
                    "First completed payment by sender: +20"
            );
        }

        // 6. Transaction frequency analysis.
        Instant endTime = transaction.getCreatedAt();

        Instant startTime = endTime.minus(FREQUENCY_WINDOW);

        long recentPayments =
                transactionRepository.countTransactionsInTimeWindow(
                        senderId,
                        TransactionType.PAYMENT,
                        TransactionStatus.COMPLETED,
                        startTime,
                        endTime
                );

        if (recentPayments > FREQUENCY_THRESHOLD) {

            score += HIGH_FREQUENCY_POINTS;

            reasons.add(
                    "More than 5 completed payments within 10 minutes: +25"
            );
        }

        // 7. Reserved for future verified suspicious indicators.
        // No points are added without an actual data source.

        // 8. Keep score within 0-100.
        score = Math.min(score, MAX_SCORE);

        // 9. Classify transaction.
        RiskLevel riskLevel = classifyRisk(score);

        // 10. Build explainable assessment.
        String explanation = reasons.isEmpty()
                ? "No configured risk indicators were triggered."
                : String.join("; ", reasons);

        ComplianceAssessment assessment =
                ComplianceAssessment.create(
                        transaction,
                        score,
                        riskLevel,
                        explanation
                );

        // 11. Persist assessment.
        ComplianceAssessment savedAssessment =
                assessmentRepository.save(assessment);

        // 12. Publish event for AI explanation generation.
        eventPublisher.publishEvent(
                new ComplianceAssessmentCreatedEvent(
                savedAssessment.getId()
        )
);

return savedAssessment;
    }

    private RiskLevel classifyRisk(int score) {

        if (score >= 60) {
            return RiskLevel.HIGH;
        }

        if (score >= 30) {
            return RiskLevel.MEDIUM;
        }

        return RiskLevel.LOW;
    }
}
