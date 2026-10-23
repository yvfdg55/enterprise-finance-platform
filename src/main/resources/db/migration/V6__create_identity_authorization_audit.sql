CREATE TABLE identity_authorization_audit (
    id UUID PRIMARY KEY,
    actor_user_id UUID NOT NULL,
    action VARCHAR(64) NOT NULL CHECK (action IN (
        'USER_CREATED',
        'USER_ACTIVATED',
        'ROLE_CREATED',
        'PERMISSION_CREATED',
        'USER_ROLE_ASSIGNED',
        'ROLE_PERMISSION_GRANTED'
    )),
    target_user_id UUID,
    role_id UUID,
    permission_id UUID,
    trace_id VARCHAR(64),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_identity_auth_audit_actor_time
    ON identity_authorization_audit(actor_user_id, occurred_at DESC);
CREATE INDEX idx_identity_auth_audit_target_time
    ON identity_authorization_audit(target_user_id, occurred_at DESC);
