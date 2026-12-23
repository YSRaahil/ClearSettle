
package com.clearsettle.service;

import com.clearsettle.entity.ComplianceAssessment;
import com.clearsettle.repository.ComplianceAssessmentRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ComplianceExplanationPersistenceService {

    private final ComplianceAssessmentRepository assessmentRepository;

    public ComplianceExplanationPersistenceService(
            ComplianceAssessmentRepository assessmentRepository
    ) {
        this.assessmentRepository = assessmentRepository;
    }

    @Transactional
    public void saveExplanation(
            UUID assessmentId,
            String explanation
    ) {
        ComplianceAssessment assessment =
                assessmentRepository.findByIdForUpdate(assessmentId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Assessment not found: " + assessmentId
                                )
                        );

        assessment.setAiExplanation(explanation);
    }
}
