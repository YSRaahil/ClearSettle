
package com.clearsettle.service;

import com.clearsettle.entity.ComplianceAssessment;
import com.clearsettle.repository.ComplianceAssessmentRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class AiComplianceCopilotService {

    private static final Logger log =
            LoggerFactory.getLogger(AiComplianceCopilotService.class);

    private final ChatClient chatClient;
    private final ComplianceAssessmentRepository assessmentRepository;
    private final ComplianceExplanationPersistenceService persistenceService;

    public AiComplianceCopilotService(
            ChatClient.Builder chatClientBuilder,
            ComplianceAssessmentRepository assessmentRepository,
            ComplianceExplanationPersistenceService persistenceService
    ) {
        this.chatClient = chatClientBuilder.build();
        this.assessmentRepository = assessmentRepository;
        this.persistenceService = persistenceService;
    }

    public void generateExplanation(UUID assessmentId) {

        try {
            String explanation = generateAiExplanation(assessmentId);

            if (explanation == null || explanation.isBlank()) {
                log.warn(
                        "AI returned an empty explanation for assessment {}",
                        assessmentId
                );
                return;
            }

            persistenceService.saveExplanation(assessmentId, explanation);

            log.info(
                    "AI explanation saved for assessment {}",
                    assessmentId
            );

        } catch (Exception exception) {
            log.error(
                    "AI explanation generation failed for assessment {}",
                    assessmentId,
                    exception
            );
        }
    }

    private String generateAiExplanation(UUID assessmentId) {

        ComplianceAssessment assessment =
                assessmentRepository.findById(assessmentId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Assessment not found: " + assessmentId
                                )
                        );

        return chatClient.prompt()
                .system("""
                        You are an AI compliance copilot for a fintech payment system.

                        Explain transaction risk indicators clearly and objectively.
                        Use only the supplied information.
                        Never invent suspicious activity or missing evidence.
                        Never change or recommend overriding the deterministic risk score.
                        Your explanation is advisory and intended for a human compliance officer.

                        Keep the response concise and structured:
                        1. Risk summary
                        2. Triggered indicators
                        3. Recommended verification steps
                        """)
                .user("""
                        Assessment ID: %s
                        Risk score: %d/100
                        Risk level: %s
                        Deterministic reasons: %s

                        Generate the compliance explanation.
                        """.formatted(
                        assessment.getId(),
                        assessment.getRiskScore(),
                        assessment.getRiskLevel(),
                        assessment.getReasons()
                ))
                .call()
                .content();
    }
}
