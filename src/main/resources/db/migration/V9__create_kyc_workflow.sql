CREATE TABLE kyc_document_types (
    code VARCHAR(64) PRIMARY KEY,
    applies_to_customer_type VARCHAR(16) NOT NULL
        CHECK (applies_to_customer_type IN ('INDIVIDUAL', 'COMPANY', 'ANY')),
    display_message_key VARCHAR(128) NOT NULL,
    max_file_size_bytes BIGINT NOT NULL CHECK (max_file_size_bytes BETWEEN 1 AND 52428800),
    requires_expiry_date BOOLEAN NOT NULL DEFAULT FALSE,
    active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE kyc_document_type_mime_types (
    document_type_code VARCHAR(64) NOT NULL REFERENCES kyc_document_types(code) ON DELETE CASCADE,
    mime_type VARCHAR(100) NOT NULL,
    PRIMARY KEY (document_type_code, mime_type)
);

CREATE TABLE kyc_document_type_required_fields (
    document_type_code VARCHAR(64) NOT NULL REFERENCES kyc_document_types(code) ON DELETE CASCADE,
    field_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (document_type_code, field_code)
);

CREATE TABLE kyc_document_type_consistency_fields (
    document_type_code VARCHAR(64) NOT NULL REFERENCES kyc_document_types(code) ON DELETE CASCADE,
    field_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (document_type_code, field_code)
);

CREATE TABLE kyc_cases (
    id UUID PRIMARY KEY,
    customer_profile_id UUID NOT NULL REFERENCES customer_profiles(id) ON DELETE RESTRICT,
    applicant_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    status VARCHAR(32) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'REJECTED', 'NEEDS_RESUBMISSION')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_kyc_cases_applicant_created ON kyc_cases(applicant_user_id, created_at DESC);
CREATE INDEX idx_kyc_cases_status_created ON kyc_cases(status, created_at);

CREATE TABLE kyc_documents (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES kyc_cases(id) ON DELETE RESTRICT,
    document_type_code VARCHAR(64) NOT NULL REFERENCES kyc_document_types(code),
    version INTEGER NOT NULL CHECK (version > 0),
    storage_key VARCHAR(64) NOT NULL UNIQUE,
    detected_mime_type VARCHAR(100) NOT NULL,
    file_size_bytes BIGINT NOT NULL CHECK (file_size_bytes > 0),
    sha256_hex CHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN
        ('UPLOADED', 'PROCESSING', 'PENDING_REVIEW', 'VERIFIED', 'REJECTED', 'NEEDS_RESUBMISSION')),
    uploaded_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (case_id, document_type_code, version)
);

CREATE INDEX idx_kyc_documents_case_type_version
    ON kyc_documents(case_id, document_type_code, version DESC);
CREATE INDEX idx_kyc_documents_status_created ON kyc_documents(status, created_at);

CREATE TABLE kyc_document_extraction_results (
    id UUID PRIMARY KEY,
    document_id UUID NOT NULL REFERENCES kyc_documents(id) ON DELETE RESTRICT,
    provider_code VARCHAR(64) NOT NULL,
    result_status VARCHAR(32) NOT NULL CHECK (result_status IN ('EXTRACTED', 'UNAVAILABLE', 'FAILED')),
    encrypted_fields BYTEA,
    confidence NUMERIC(5,4) CHECK (confidence IS NULL OR (confidence >= 0 AND confidence <= 1)),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_kyc_extraction_document_created
    ON kyc_document_extraction_results(document_id, created_at DESC);

CREATE TABLE kyc_document_rule_results (
    id UUID PRIMARY KEY,
    document_id UUID NOT NULL REFERENCES kyc_documents(id) ON DELETE RESTRICT,
    rule_code VARCHAR(64) NOT NULL,
    result VARCHAR(24) NOT NULL CHECK (result IN ('PASS', 'FAIL', 'UNVERIFIED')),
    result_source VARCHAR(64) NOT NULL,
    checked_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (document_id, rule_code, checked_at)
);

CREATE TABLE kyc_identity_verification_results (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES kyc_cases(id) ON DELETE RESTRICT,
    document_id UUID REFERENCES kyc_documents(id) ON DELETE RESTRICT,
    provider_code VARCHAR(64) NOT NULL,
    result_status VARCHAR(32) NOT NULL CHECK (result_status IN
        ('VERIFIED', 'REJECTED', 'UNAVAILABLE', 'NOT_CONFIGURED', 'FAILED')),
    result_source VARCHAR(64) NOT NULL,
    confidence NUMERIC(5,4) CHECK (confidence IS NULL OR (confidence >= 0 AND confidence <= 1)),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE kyc_document_requests (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES kyc_cases(id) ON DELETE RESTRICT,
    document_type_code VARCHAR(64) NOT NULL REFERENCES kyc_document_types(code),
    requested_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    reason_code VARCHAR(64) NOT NULL,
    request_status VARCHAR(24) NOT NULL DEFAULT 'OPEN'
        CHECK (request_status IN ('OPEN', 'FULFILLED', 'CANCELLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_kyc_document_requests_case_status
    ON kyc_document_requests(case_id, request_status);

CREATE TABLE kyc_document_reviews (
    id UUID PRIMARY KEY,
    document_id UUID NOT NULL REFERENCES kyc_documents(id) ON DELETE RESTRICT,
    applicant_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    reviewer_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    recommendation VARCHAR(32) NOT NULL CHECK (recommendation IN ('VERIFIED', 'REJECTED', 'NEEDS_RESUBMISSION')),
    reason_code VARCHAR(64) NOT NULL,
    approval_status VARCHAR(24) NOT NULL DEFAULT 'PENDING'
        CHECK (approval_status IN ('PENDING', 'APPROVED', 'DECLINED')),
    approver_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_at TIMESTAMPTZ,
    CHECK (applicant_user_id <> reviewer_user_id),
    CHECK (approver_user_id IS NULL OR (approver_user_id <> reviewer_user_id
        AND approver_user_id <> applicant_user_id))
);

CREATE UNIQUE INDEX idx_kyc_one_pending_review_per_document
    ON kyc_document_reviews(document_id) WHERE approval_status = 'PENDING';
CREATE INDEX idx_kyc_reviews_queue ON kyc_document_reviews(approval_status, created_at);

CREATE TABLE kyc_audit_events (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES kyc_cases(id) ON DELETE RESTRICT,
    document_id UUID REFERENCES kyc_documents(id) ON DELETE RESTRICT,
    actor_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    event_code VARCHAR(64) NOT NULL,
    previous_state VARCHAR(32),
    new_state VARCHAR(32),
    reason_code VARCHAR(64),
    trace_id VARCHAR(64),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_kyc_audit_case_time ON kyc_audit_events(case_id, occurred_at DESC);

INSERT INTO kyc_document_types(code, applies_to_customer_type, display_message_key, max_file_size_bytes, requires_expiry_date) VALUES
    ('EGYPTIAN_NATIONAL_ID_FRONT', 'INDIVIDUAL', 'kyc.document.egyptian_national_id_front', 10485760, FALSE),
    ('EGYPTIAN_NATIONAL_ID_BACK', 'INDIVIDUAL', 'kyc.document.egyptian_national_id_back', 10485760, FALSE),
    ('PASSPORT', 'INDIVIDUAL', 'kyc.document.passport', 10485760, TRUE),
    ('PROOF_OF_ADDRESS', 'ANY', 'kyc.document.proof_of_address', 10485760, FALSE),
    ('COMPANY_REGISTRATION', 'COMPANY', 'kyc.document.company_registration', 15728640, FALSE);

INSERT INTO kyc_document_type_mime_types(document_type_code, mime_type)
SELECT types.code, mime.mime_type
FROM kyc_document_types types
CROSS JOIN (VALUES ('application/pdf'), ('image/jpeg'), ('image/png')) AS mime(mime_type);

INSERT INTO kyc_document_type_required_fields(document_type_code, field_code) VALUES
    ('EGYPTIAN_NATIONAL_ID_FRONT', 'full_name'),
    ('PASSPORT', 'full_name'),
    ('PASSPORT', 'expiry_date'),
    ('PROOF_OF_ADDRESS', 'address'),
    ('COMPANY_REGISTRATION', 'legal_name');

INSERT INTO kyc_document_type_consistency_fields(document_type_code, field_code) VALUES
    ('EGYPTIAN_NATIONAL_ID_FRONT', 'full_name'),
    ('PASSPORT', 'full_name'),
    ('COMPANY_REGISTRATION', 'legal_name');
