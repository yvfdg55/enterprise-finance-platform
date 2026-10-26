INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition)
VALUES ('LOAN_APPLICATION', 'HIGHLY_SENSITIVE', TRUE)
ON CONFLICT (category_code) DO NOTHING;

CREATE TABLE loan_applications (
    loan_application_id UUID PRIMARY KEY,
    owner_identity_user_id UUID NOT NULL REFERENCES identity_users(id),
    requested_amount NUMERIC(19,2) NOT NULL CHECK (requested_amount > 0),
    currency_code CHAR(3) NOT NULL CHECK (currency_code ~ '^[A-Z]{3}$'),
    requested_term_months INTEGER NOT NULL CHECK (requested_term_months BETWEEN 1 AND 360),
    workflow_request_id UUID NOT NULL UNIQUE REFERENCES workflow_requests(request_id),
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE,
    request_hash CHAR(64) NOT NULL,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_loan_applications_owner_created
    ON loan_applications(owner_identity_user_id, created_at DESC, loan_application_id);

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:loans:apply:own')::uuid, 'loans:apply:own'),
    (md5('permission:loans:read:own')::uuid, 'loans:read:own'),
    (md5('permission:loans:read:any')::uuid, 'loans:read:any'),
    (md5('permission:loans:review')::uuid, 'loans:review')
ON CONFLICT (code) DO NOTHING;

INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes, enabled)
VALUES (
    md5('workflow-policy:LOAN_APPLICATION_REVIEW')::uuid,
    'LOAN_APPLICATION_REVIEW', 'LOAN_APPLICATION_REVIEW', 'LOAN_APPLICATION',
    'loans:apply:own', 10080, TRUE)
ON CONFLICT (policy_code) DO NOTHING;

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
VALUES (md5('workflow-policy:LOAN_APPLICATION_REVIEW')::uuid, 1, 'loans:review')
ON CONFLICT (policy_id, step_order) DO NOTHING;
