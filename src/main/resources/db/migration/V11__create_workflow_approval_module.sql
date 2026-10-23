CREATE TABLE workflow_policies (
    policy_id UUID PRIMARY KEY,
    policy_code VARCHAR(64) NOT NULL UNIQUE
        CHECK (policy_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    request_type VARCHAR(64) NOT NULL
        CHECK (request_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    resource_type VARCHAR(64) NOT NULL
        CHECK (resource_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    requester_authority VARCHAR(96) NOT NULL
        CHECK (requester_authority ~ '^[a-z][a-z0-9:_-]{0,95}$'),
    default_expiry_minutes INTEGER NOT NULL CHECK (default_expiry_minutes BETWEEN 1 AND 43200),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE workflow_policy_steps (
    policy_id UUID NOT NULL REFERENCES workflow_policies(policy_id) ON DELETE CASCADE,
    step_order SMALLINT NOT NULL CHECK (step_order BETWEEN 1 AND 10),
    approver_authority VARCHAR(96) NOT NULL
        CHECK (approver_authority ~ '^[a-z][a-z0-9:_-]{0,95}$'),
    PRIMARY KEY (policy_id, step_order),
    UNIQUE (policy_id, approver_authority)
);

CREATE TABLE workflow_requests (
    request_id UUID PRIMARY KEY,
    policy_id UUID NOT NULL REFERENCES workflow_policies(policy_id) ON DELETE RESTRICT,
    policy_code VARCHAR(64) NOT NULL CHECK (policy_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    request_type VARCHAR(64) NOT NULL CHECK (request_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    resource_type VARCHAR(64) NOT NULL CHECK (resource_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    resource_id UUID NOT NULL,
    owner_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    current_step SMALLINT NOT NULL CHECK (current_step BETWEEN 1 AND 10),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    decision_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    decision_at TIMESTAMPTZ,
    decision_reason_code VARCHAR(64) CHECK
        (decision_reason_code IS NULL OR decision_reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    cancelled_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    cancelled_at TIMESTAMPTZ,
    cancellation_reason_code VARCHAR(64) CHECK
        (cancellation_reason_code IS NULL OR cancellation_reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    CHECK ((status IN ('APPROVED', 'REJECTED') AND decision_by_user_id IS NOT NULL AND decision_at IS NOT NULL)
        OR (status IN ('PENDING', 'CANCELLED') AND decision_by_user_id IS NULL AND decision_at IS NULL)),
    CHECK ((status = 'CANCELLED' AND cancelled_at IS NOT NULL)
        OR (status <> 'CANCELLED' AND cancelled_at IS NULL))
);

CREATE INDEX idx_workflow_requests_creator_created
    ON workflow_requests(created_by_user_id, created_at DESC);
CREATE INDEX idx_workflow_requests_owner_created
    ON workflow_requests(owner_user_id, created_at DESC);
CREATE INDEX idx_workflow_requests_status_expiry
    ON workflow_requests(status, expires_at);
CREATE INDEX idx_workflow_requests_resource
    ON workflow_requests(resource_type, resource_id, created_at DESC);

CREATE TABLE workflow_request_steps (
    request_id UUID NOT NULL REFERENCES workflow_requests(request_id) ON DELETE RESTRICT,
    step_order SMALLINT NOT NULL CHECK (step_order BETWEEN 1 AND 10),
    required_authority VARCHAR(96) NOT NULL
        CHECK (required_authority ~ '^[a-z][a-z0-9:_-]{0,95}$'),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    approver_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    decision_at TIMESTAMPTZ,
    decision_reason_code VARCHAR(64) CHECK
        (decision_reason_code IS NULL OR decision_reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    PRIMARY KEY (request_id, step_order),
    CHECK ((status IN ('APPROVED', 'REJECTED') AND approver_user_id IS NOT NULL AND decision_at IS NOT NULL)
        OR (status IN ('PENDING', 'CANCELLED') AND approver_user_id IS NULL AND decision_at IS NULL))
);

CREATE INDEX idx_workflow_steps_actionable
    ON workflow_request_steps(required_authority, request_id, step_order) WHERE status = 'PENDING';

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:workflow:requests:create')::uuid, 'workflow:requests:create'),
    (md5('permission:workflow:requests:create:any')::uuid, 'workflow:requests:create:any'),
    (md5('permission:workflow:requests:read:any')::uuid, 'workflow:requests:read:any'),
    (md5('permission:workflow:requests:cancel:any')::uuid, 'workflow:requests:cancel:any'),
    (md5('permission:workflow:policies:manage')::uuid, 'workflow:policies:manage'),
    (md5('permission:workflow:approve:generic')::uuid, 'workflow:approve:generic')
ON CONFLICT (code) DO NOTHING;

-- A non-financial sample policy demonstrates sequential approval without granting any role.
INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes, enabled)
VALUES (
    md5('workflow-policy:GENERIC_CHANGE')::uuid, 'GENERIC_CHANGE', 'GENERIC_CHANGE', 'GENERIC_RESOURCE',
    'workflow:requests:create', 1440, TRUE);

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
VALUES (md5('workflow-policy:GENERIC_CHANGE')::uuid, 1, 'workflow:approve:generic');
