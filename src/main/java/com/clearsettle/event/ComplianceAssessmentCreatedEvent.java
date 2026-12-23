
package com.clearsettle.event;

import java.util.UUID;

public record ComplianceAssessmentCreatedEvent(
        UUID assessmentId
) {
}
