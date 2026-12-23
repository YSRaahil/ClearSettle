
-- ClearSettle V4: Compliance assessment and review records

CREATE TABLE compliance_assessments (
    id UUID PRIMARY KEY,

    transaction_id UUID NOT NULL,

    risk_score INTEGER NOT NULL,
    risk_level VARCHAR(10) NOT NULL,

    reasons TEXT NOT NULL,
    ai_explanation TEXT,

    review_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    reviewed_by UUID,
    review_notes VARCHAR(1000),

    assessed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_at TIMESTAMPTZ,

    CONSTRAINT fk_assessment_transaction
        FOREIGN KEY (transaction_id)
        REFERENCES transactions(id)
        ON DELETE RESTRICT,

    CONSTRAINT fk_assessment_reviewer
        FOREIGN KEY (reviewed_by)
        REFERENCES users(id)
        ON DELETE RESTRICT,

    CONSTRAINT chk_assessment_risk_score
        CHECK (risk_score BETWEEN 0 AND 100),

    CONSTRAINT chk_assessment_risk_level
        CHECK (risk_level IN ('LOW', 'MEDIUM', 'HIGH')),

    CONSTRAINT chk_assessment_review_status
        CHECK (review_status IN ('PENDING', 'APPROVED', 'REJECTED')),

    CONSTRAINT chk_assessment_review_consistency
        CHECK (
            (review_status = 'PENDING'
                AND reviewed_by IS NULL
                AND reviewed_at IS NULL)
            OR
            (review_status IN ('APPROVED', 'REJECTED')
                AND reviewed_by IS NOT NULL
                AND reviewed_at IS NOT NULL)
        )
);

CREATE INDEX idx_assessments_transaction
    ON compliance_assessments(transaction_id, assessed_at DESC);

CREATE INDEX idx_assessments_review_status
    ON compliance_assessments(review_status, assessed_at DESC);
