
package com.clearsettle.dto;

import com.clearsettle.entity.ComplianceReviewStatus;
import com.clearsettle.entity.RiskLevel;

import java.time.Instant;
import java.util.UUID;

public record ComplianceAssessmentResponse(
        UUID assessmentId,
        UUID transactionId,
        int riskScore,
        RiskLevel riskLevel,
        String reasons,
        String aiExplanation,
        ComplianceReviewStatus reviewStatus,
        UUID reviewedBy,
        String reviewerEmail,
        String reviewNotes,
        Instant assessedAt,
        Instant reviewedAt
) {
}
