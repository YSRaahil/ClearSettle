
package com.clearsettle.service;

import com.clearsettle.dto.ComplianceAssessmentResponse;
import com.clearsettle.dto.ComplianceReviewRequest;
import com.clearsettle.entity.ComplianceAssessment;
import com.clearsettle.entity.ComplianceReviewStatus;
import com.clearsettle.entity.Role;
import com.clearsettle.entity.User;
import com.clearsettle.repository.ComplianceAssessmentRepository;
import com.clearsettle.repository.UserRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class ComplianceService {

    private final ComplianceAssessmentRepository assessmentRepository;
    private final UserRepository userRepository;

    public ComplianceService(
            ComplianceAssessmentRepository assessmentRepository,
            UserRepository userRepository
    ) {
        this.assessmentRepository = assessmentRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public ComplianceAssessmentResponse getAssessment(UUID assessmentId) {

        ComplianceAssessment assessment = assessmentRepository
                .findById(assessmentId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Compliance assessment not found"
                ));

        return toResponse(assessment);
    }

    @Transactional
    public ComplianceAssessmentResponse reviewAssessment(
            UUID assessmentId,
            String reviewerEmail,
            ComplianceReviewRequest request
    ) {

        if (request == null || request.decision() == null ||
                request.decision() == ComplianceReviewStatus.PENDING) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Decision must be APPROVED or REJECTED"
            );
        }

        if (request.notes() != null && request.notes().length() > 1000) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Review notes cannot exceed 1000 characters"
            );
        }

        // Lock assessment before checking or changing its status.
        ComplianceAssessment assessment = assessmentRepository
                .findByIdForUpdate(assessmentId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Compliance assessment not found"
                ));

        User reviewer = userRepository
                .findByEmail(reviewerEmail)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated reviewer not found"
                ));

        if (reviewer.getRole() != Role.ROLE_COMPLIANCE_OFFICER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Compliance officer access required"
            );
        }

        if (assessment.getReviewStatus() !=
                ComplianceReviewStatus.PENDING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Assessment has already been reviewed"
            );
        }

        assessment.review(
                request.decision(),
                reviewer,
                request.notes() == null ? null : request.notes().trim()
        );

        // JPA dirty checking persists the change at transaction commit.
        return toResponse(assessment);
    }

    private ComplianceAssessmentResponse toResponse(
            ComplianceAssessment assessment
    ) {

        User reviewer = assessment.getReviewedBy();

        return new ComplianceAssessmentResponse(
                assessment.getId(),
                assessment.getTransaction().getId(),
                assessment.getRiskScore(),
                assessment.getRiskLevel(),
                assessment.getReasons(),
                assessment.getAiExplanation(),
                assessment.getReviewStatus(),
                reviewer == null ? null : reviewer.getId(),
                reviewer == null ? null : reviewer.getEmail(),
                assessment.getReviewNotes(),
                assessment.getAssessedAt(),
                assessment.getReviewedAt()
        );
    }
}
