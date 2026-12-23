
package com.clearsettle.repository;

import com.clearsettle.entity.ComplianceAssessment;
import com.clearsettle.entity.ComplianceReviewStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ComplianceAssessmentRepository
        extends JpaRepository<ComplianceAssessment, UUID> {

    List<ComplianceAssessment>
    findByTransaction_IdOrderByAssessedAtDesc(UUID transactionId);

    List<ComplianceAssessment>
    findByReviewStatusOrderByAssessedAtDesc(
            ComplianceReviewStatus reviewStatus
    );

    Optional<ComplianceAssessment>
    findByIdAndReviewStatus(
            UUID id,
            ComplianceReviewStatus reviewStatus
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT a
        FROM ComplianceAssessment a
        WHERE a.id = :assessmentId
    """)
    Optional<ComplianceAssessment> findByIdForUpdate(
            @Param("assessmentId") UUID assessmentId
    );
}
