ALTER TABLE identity_users
    DROP CONSTRAINT identity_users_status_check;

UPDATE identity_users
SET status = CASE status
    WHEN 'PENDING' THEN 'PENDING_ACTIVATION'
    WHEN 'DISABLED' THEN 'CLOSED'
    ELSE status
END;

ALTER TABLE identity_users
    ADD CONSTRAINT identity_users_status_check
        CHECK (status IN ('PENDING_ACTIVATION', 'ACTIVE', 'SUSPENDED', 'CLOSED'));

CREATE TABLE identity_user_lifecycle_audit (
    id UUID PRIMARY KEY,
    actor_user_id UUID NOT NULL REFERENCES identity_users(id),
    target_user_id UUID NOT NULL REFERENCES identity_users(id),
    previous_status VARCHAR(24) NOT NULL
        CHECK (previous_status IN ('PENDING_ACTIVATION', 'ACTIVE', 'SUSPENDED', 'CLOSED')),
    new_status VARCHAR(24) NOT NULL
        CHECK (new_status IN ('PENDING_ACTIVATION', 'ACTIVE', 'SUSPENDED', 'CLOSED')),
    reason_code VARCHAR(48) NOT NULL
        CHECK (reason_code IN ('ADMINISTRATIVE_REVIEW', 'SECURITY_CONCERN', 'USER_REQUEST', 'POLICY_VIOLATION')),
    trace_id VARCHAR(64),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (actor_user_id <> target_user_id),
    CHECK (previous_status <> new_status)
);

CREATE INDEX idx_identity_lifecycle_audit_target_time
    ON identity_user_lifecycle_audit(target_user_id, occurred_at DESC);
CREATE INDEX idx_identity_lifecycle_audit_actor_time
    ON identity_user_lifecycle_audit(actor_user_id, occurred_at DESC);
