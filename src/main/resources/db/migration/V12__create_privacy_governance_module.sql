CREATE TABLE privacy_data_categories (
    category_code VARCHAR(64) PRIMARY KEY CHECK (category_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    classification VARCHAR(24) NOT NULL
        CHECK (classification IN ('PUBLIC', 'INTERNAL', 'CONFIDENTIAL', 'HIGHLY_SENSITIVE')),
    protected_from_disposition BOOLEAN NOT NULL DEFAULT FALSE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition) VALUES
    ('IDENTITY_ACCOUNT', 'CONFIDENTIAL', FALSE),
    ('IDENTITY_CREDENTIALS', 'HIGHLY_SENSITIVE', TRUE),
    ('IDENTITY_MFA_SECRET', 'HIGHLY_SENSITIVE', TRUE),
    ('CUSTOMER_PROFILE', 'CONFIDENTIAL', FALSE),
    ('KYC_CASE', 'HIGHLY_SENSITIVE', FALSE),
    ('KYC_DOCUMENT', 'HIGHLY_SENSITIVE', FALSE),
    ('KYC_EXTRACTED_FIELDS', 'HIGHLY_SENSITIVE', FALSE),
    ('AUDIT_EVENT', 'CONFIDENTIAL', TRUE),
    ('WORKFLOW_REQUEST', 'CONFIDENTIAL', FALSE),
    ('SESSION_TOKEN', 'HIGHLY_SENSITIVE', TRUE),
    ('APPLICATION_LOG', 'INTERNAL', FALSE),
    ('PUBLIC_REFERENCE', 'PUBLIC', FALSE);

CREATE TABLE privacy_retention_policies (
    policy_id UUID PRIMARY KEY,
    category_code VARCHAR(64) NOT NULL REFERENCES privacy_data_categories(category_code) ON DELETE RESTRICT,
    version INTEGER NOT NULL CHECK (version >= 0),
    status VARCHAR(24) NOT NULL
        CHECK (status IN ('UNCONFIGURED', 'PENDING_APPROVAL', 'ACTIVE', 'REJECTED', 'SUPERSEDED')),
    retention_mode VARCHAR(24) NOT NULL
        CHECK (retention_mode IN ('UNCONFIGURED', 'TIME_BOUND', 'EVENT_BASED', 'REVIEW_ONLY')),
    retention_days INTEGER CHECK (retention_days IS NULL OR retention_days BETWEEN 1 AND 365000),
    disposition_action VARCHAR(24) NOT NULL
        CHECK (disposition_action IN ('MANUAL_REVIEW', 'RETAIN_ONLY', 'ERASURE', 'ANONYMIZATION')),
    policy_reference_code VARCHAR(128) CHECK
        (policy_reference_code IS NULL OR policy_reference_code ~ '^[A-Z0-9][A-Z0-9._:/-]{0,127}$'),
    proposed_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    proposed_at TIMESTAMPTZ,
    approved_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    approved_at TIMESTAMPTZ,
    reason_code VARCHAR(64) CHECK (reason_code IS NULL OR reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    UNIQUE (category_code, version),
    CHECK ((retention_mode = 'TIME_BOUND' AND retention_days IS NOT NULL)
        OR (retention_mode <> 'TIME_BOUND' AND retention_days IS NULL)),
    CHECK ((status = 'ACTIVE' AND policy_reference_code IS NOT NULL
            AND approved_by_user_id IS NOT NULL AND approved_at IS NOT NULL)
        OR status <> 'ACTIVE'),
    CHECK (approved_by_user_id IS NULL OR proposed_by_user_id IS NULL
        OR approved_by_user_id <> proposed_by_user_id)
);

CREATE UNIQUE INDEX idx_privacy_one_pending_policy_per_category
    ON privacy_retention_policies(category_code) WHERE status = 'PENDING_APPROVAL';
CREATE UNIQUE INDEX idx_privacy_one_active_policy_per_category
    ON privacy_retention_policies(category_code) WHERE status = 'ACTIVE';
CREATE INDEX idx_privacy_retention_status ON privacy_retention_policies(status, category_code, version DESC);

INSERT INTO privacy_retention_policies(
    policy_id, category_code, version, status, retention_mode, retention_days, disposition_action)
SELECT md5('privacy-unconfigured:' || category_code)::uuid, category_code, 0,
       'UNCONFIGURED', 'UNCONFIGURED', NULL, 'MANUAL_REVIEW'
FROM privacy_data_categories;

CREATE TABLE privacy_legal_holds (
    hold_id UUID PRIMARY KEY,
    category_code VARCHAR(64) NOT NULL REFERENCES privacy_data_categories(category_code) ON DELETE RESTRICT,
    resource_type VARCHAR(64),
    resource_id UUID,
    subject_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    legal_reference_code VARCHAR(128) NOT NULL
        CHECK (legal_reference_code ~ '^[A-Z0-9][A-Z0-9._:/-]{0,127}$'),
    hold_reason_code VARCHAR(64) NOT NULL CHECK (hold_reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    placed_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    placed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    cleared_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    cleared_at TIMESTAMPTZ,
    clear_reason_code VARCHAR(64) CHECK (clear_reason_code IS NULL OR clear_reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    CHECK ((active AND cleared_by_user_id IS NULL AND cleared_at IS NULL)
        OR (NOT active AND cleared_by_user_id IS NOT NULL AND cleared_at IS NOT NULL))
);

CREATE INDEX idx_privacy_active_holds_resource
    ON privacy_legal_holds(category_code, resource_type, resource_id) WHERE active = TRUE;
CREATE INDEX idx_privacy_active_holds_subject
    ON privacy_legal_holds(category_code, subject_user_id) WHERE active = TRUE;

CREATE TABLE privacy_data_requests (
    request_id UUID PRIMARY KEY,
    request_type VARCHAR(24) NOT NULL
        CHECK (request_type IN ('ACCESS', 'CORRECTION', 'ERASURE', 'ANONYMIZATION')),
    category_code VARCHAR(64) NOT NULL REFERENCES privacy_data_categories(category_code) ON DELETE RESTRICT,
    resource_type VARCHAR(64) NOT NULL,
    resource_id UUID NOT NULL,
    subject_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    requested_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'FULFILLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    decided_at TIMESTAMPTZ,
    decision_reason_code VARCHAR(64) CHECK
        (decision_reason_code IS NULL OR decision_reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    fulfilled_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    fulfilled_at TIMESTAMPTZ,
    fulfillment_code VARCHAR(64) CHECK (fulfillment_code IS NULL OR fulfillment_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    CHECK ((status IN ('APPROVED', 'REJECTED') AND decided_by_user_id IS NOT NULL AND decided_at IS NOT NULL)
        OR (status IN ('PENDING', 'CANCELLED', 'FULFILLED'))),
    CHECK ((status = 'FULFILLED' AND fulfilled_by_user_id IS NOT NULL AND fulfilled_at IS NOT NULL)
        OR (status <> 'FULFILLED' AND fulfilled_by_user_id IS NULL AND fulfilled_at IS NULL))
);

CREATE INDEX idx_privacy_requests_subject ON privacy_data_requests(subject_user_id, created_at DESC);
CREATE INDEX idx_privacy_requests_requester ON privacy_data_requests(requested_by_user_id, created_at DESC);
CREATE INDEX idx_privacy_requests_status ON privacy_data_requests(status, created_at);

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:privacy:data:access:internal')::uuid, 'privacy:data:access:internal'),
    (md5('permission:privacy:data:access:confidential')::uuid, 'privacy:data:access:confidential'),
    (md5('permission:privacy:data:access:highly_sensitive')::uuid, 'privacy:data:access:highly_sensitive'),
    (md5('permission:privacy:classification:manage')::uuid, 'privacy:classification:manage'),
    (md5('permission:privacy:retention:propose')::uuid, 'privacy:retention:propose'),
    (md5('permission:privacy:retention:approve')::uuid, 'privacy:retention:approve'),
    (md5('permission:privacy:holds:manage')::uuid, 'privacy:holds:manage'),
    (md5('permission:privacy:requests:create')::uuid, 'privacy:requests:create'),
    (md5('permission:privacy:requests:review')::uuid, 'privacy:requests:review'),
    (md5('permission:privacy:requests:read:any')::uuid, 'privacy:requests:read:any'),
    (md5('permission:privacy:requests:fulfill')::uuid, 'privacy:requests:fulfill')
ON CONFLICT (code) DO NOTHING;
