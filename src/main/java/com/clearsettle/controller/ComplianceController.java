
package com.clearsettle.controller;

import com.clearsettle.dto.ComplianceAssessmentResponse;
import com.clearsettle.dto.ComplianceReviewRequest;
import com.clearsettle.service.ComplianceService;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/compliance")
public class ComplianceController {

    private final ComplianceService complianceService;

    public ComplianceController(ComplianceService complianceService) {
        this.complianceService = complianceService;
    }

    @GetMapping("/{assessmentId}")
    public ResponseEntity<ComplianceAssessmentResponse> getAssessment(
            @PathVariable UUID assessmentId
    ) {

        return ResponseEntity.ok(
                complianceService.getAssessment(assessmentId)
        );
    }

    @PatchMapping("/{assessmentId}/review")
    public ResponseEntity<ComplianceAssessmentResponse> reviewAssessment(
            @PathVariable UUID assessmentId,
            @RequestBody ComplianceReviewRequest request,
            Authentication authentication
    ) {

        ComplianceAssessmentResponse response =
                complianceService.reviewAssessment(
                        assessmentId,
                        authentication.getName(),
                        request
                );

        return ResponseEntity.ok(response);
    }
}
