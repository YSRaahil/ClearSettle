
package com.clearsettle.service;

import com.clearsettle.event.ComplianceAssessmentCreatedEvent;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@ConditionalOnProperty(
        prefix = "clearsettle.compliance.ai",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)

@Component
public class ComplianceAssessmentEventListener {

    private final AiComplianceCopilotService aiComplianceCopilotService;

    public ComplianceAssessmentEventListener(
            AiComplianceCopilotService aiComplianceCopilotService
    ) {
        this.aiComplianceCopilotService = aiComplianceCopilotService;
    }

    @Async("complianceAiExecutor")
    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT
    )
    public void handleAssessmentCreated(
            ComplianceAssessmentCreatedEvent event
    ) {

        aiComplianceCopilotService.generateExplanation(
                event.assessmentId()
        );
    }
}
