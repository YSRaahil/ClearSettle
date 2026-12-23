
package com.clearsettle.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "compliance_assessments",
    indexes = {
        @Index(
            name = "idx_assessments_transaction",
            columnList = "transaction_id, assessed_at"
        ),
        @Index(
            name = "idx_assessments_review_status",
            columnList = "review_status, assessed_at"
        )
    }
)
public class ComplianceAssessment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false)
    private Transaction transaction;

    @Column(name = "risk_score", nullable = false)
    private int riskScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "risk_level", nullable = false, length = 10)
    private RiskLevel riskLevel;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String reasons;

    @Column(name = "ai_explanation", columnDefinition = "TEXT")
    private String aiExplanation;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_status", nullable = false, length = 20)
    private ComplianceReviewStatus reviewStatus =
            ComplianceReviewStatus.PENDING;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by")
    private User reviewedBy;

    @Column(name = "review_notes", length = 1000)
    private String reviewNotes;

    @Column(name = "assessed_at", nullable = false, updatable = false)
    private Instant assessedAt;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    protected ComplianceAssessment() {
    }

    public static ComplianceAssessment create(
            Transaction transaction,
            int riskScore,
            RiskLevel riskLevel,
            String reasons
    ) {
        if (riskScore < 0 || riskScore > 100) {
            throw new IllegalArgumentException(
                    "Risk score must be between 0 and 100"
            );
        }

        ComplianceAssessment assessment = new ComplianceAssessment();
        assessment.transaction = transaction;
        assessment.riskScore = riskScore;
        assessment.riskLevel = riskLevel;
        assessment.reasons = reasons;

        return assessment;
    }

    public void review(
            ComplianceReviewStatus decision,
            User reviewer,
            String notes
    ) {
        if (reviewStatus != ComplianceReviewStatus.PENDING) {
            throw new IllegalStateException(
                    "This assessment has already been reviewed"
            );
        }

        if (decision == null ||
                decision == ComplianceReviewStatus.PENDING) {
            throw new IllegalArgumentException(
                    "Review decision must be APPROVED or REJECTED"
            );
        }

        if (reviewer == null) {
            throw new IllegalArgumentException(
                    "Reviewer is required"
            );
        }

        this.reviewStatus = decision;
        this.reviewedBy = reviewer;
        this.reviewNotes = notes;
        this.reviewedAt = Instant.now();
    }

    @PrePersist
    protected void onCreate() {
        if (assessedAt == null) {
            assessedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Transaction getTransaction() {
        return transaction;
    }

    public int getRiskScore() {
        return riskScore;
    }

    public RiskLevel getRiskLevel() {
        return riskLevel;
    }

    public String getReasons() {
        return reasons;
    }

    public String getAiExplanation() {
        return aiExplanation;
    }

    public void setAiExplanation(String aiExplanation) {
        this.aiExplanation = aiExplanation;
    }

    public ComplianceReviewStatus getReviewStatus() {
        return reviewStatus;
    }

    public User getReviewedBy() {
        return reviewedBy;
    }

    public String getReviewNotes() {
        return reviewNotes;
    }

    public Instant getAssessedAt() {
        return assessedAt;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }
}
