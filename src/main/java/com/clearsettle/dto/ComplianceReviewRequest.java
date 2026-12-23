
package com.clearsettle.dto;

import com.clearsettle.entity.ComplianceReviewStatus;

public record ComplianceReviewRequest(
        ComplianceReviewStatus decision,
        String notes
) {
}
