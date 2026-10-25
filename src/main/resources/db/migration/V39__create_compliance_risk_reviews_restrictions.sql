INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:compliance:risk:propose')::uuid, 'compliance:risk:propose'),
    (md5('permission:compliance:risk:approve')::uuid, 'compliance:risk:approve'),
    (md5('permission:compliance:review:manage')::uuid, 'compliance:review:manage'),
    (md5('permission:compliance:restriction:manage')::uuid, 'compliance:restriction:manage'),
    (md5('permission:compliance:read')::uuid, 'compliance:read')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE compliance_risk_assessments (
    assessment_id UUID PRIMARY KEY,
    customer_profile_id UUID NOT NULL REFERENCES customer_profiles(id) ON DELETE RESTRICT,
    risk_level VARCHAR(16) NOT NULL CHECK (risk_level IN ('UNASSESSED','LOW','MEDIUM','HIGH')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PROPOSED','APPROVED','DECLINED','SUPERSEDED')),
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    decision_code VARCHAR(64) CHECK (decision_code IS NULL OR decision_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    proposed_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    approved_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_at TIMESTAMPTZ,
    CHECK ((status = 'PROPOSED' AND approved_by_user_id IS NULL AND decided_at IS NULL)
        OR (status IN ('APPROVED','DECLINED','SUPERSEDED') AND approved_by_user_id IS NOT NULL AND decided_at IS NOT NULL)),
    CHECK (status <> 'APPROVED' OR decision_code IS NOT NULL)
);
CREATE INDEX idx_compliance_risk_profile_time ON compliance_risk_assessments(customer_profile_id, created_at DESC);
CREATE UNIQUE INDEX uq_compliance_current_approved_risk ON compliance_risk_assessments(customer_profile_id) WHERE status = 'APPROVED';

CREATE TABLE compliance_review_cases (
    review_case_id UUID PRIMARY KEY,
    customer_profile_id UUID NOT NULL REFERENCES customer_profiles(id) ON DELETE RESTRICT,
    case_type VARCHAR(32) NOT NULL CHECK (case_type IN ('KYC_REFRESH','AML_ALERT','MANUAL_REVIEW')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('OPEN','UNDER_REVIEW','RESOLVED','REJECTED')),
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    decision_code VARCHAR(64) CHECK (decision_code IS NULL OR decision_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    opened_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    decided_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_at TIMESTAMPTZ,
    CHECK ((status IN ('OPEN','UNDER_REVIEW') AND decided_by_user_id IS NULL AND decided_at IS NULL)
        OR (status IN ('RESOLVED','REJECTED') AND decided_by_user_id IS NOT NULL AND decided_at IS NOT NULL)),
    CHECK (status NOT IN ('RESOLVED','REJECTED') OR decision_code IS NOT NULL)
);
CREATE INDEX idx_compliance_review_profile_time ON compliance_review_cases(customer_profile_id, created_at DESC);
CREATE INDEX idx_compliance_review_queue ON compliance_review_cases(status, created_at);

CREATE TABLE compliance_restrictions (
    restriction_id UUID PRIMARY KEY,
    customer_profile_id UUID NOT NULL REFERENCES customer_profiles(id) ON DELETE RESTRICT,
    restriction_type VARCHAR(32) NOT NULL CHECK (restriction_type IN ('ACCOUNT_OPENING','OUTBOUND_TRANSFER','FULL_SERVICE')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE','RELEASED')),
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    source_review_case_id UUID REFERENCES compliance_review_cases(review_case_id) ON DELETE RESTRICT,
    placed_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    released_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    placed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    released_at TIMESTAMPTZ,
    release_reason_code VARCHAR(64),
    CHECK ((status = 'ACTIVE' AND released_by_user_id IS NULL AND released_at IS NULL)
        OR (status = 'RELEASED' AND released_by_user_id IS NOT NULL AND released_at IS NOT NULL AND release_reason_code IS NOT NULL))
);
CREATE INDEX idx_compliance_restrictions_active ON compliance_restrictions(customer_profile_id, restriction_type) WHERE status = 'ACTIVE';

CREATE TABLE compliance_decision_audit (
    decision_id UUID PRIMARY KEY,
    customer_profile_id UUID NOT NULL REFERENCES customer_profiles(id) ON DELETE RESTRICT,
    object_type VARCHAR(32) NOT NULL CHECK (object_type IN ('RISK_ASSESSMENT','REVIEW_CASE','RESTRICTION')),
    object_id UUID NOT NULL,
    decision_code VARCHAR(64) NOT NULL CHECK (decision_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    actor_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_compliance_decision_audit_object ON compliance_decision_audit(object_type, object_id, created_at DESC);
