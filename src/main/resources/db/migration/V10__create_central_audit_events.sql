CREATE TABLE audit_events (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(96) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actor_type VARCHAR(16) NOT NULL CHECK (actor_type IN ('USER', 'SYSTEM', 'ANONYMOUS')),
    actor_user_id UUID,
    source VARCHAR(64) NOT NULL,
    request_id VARCHAR(64),
    correlation_id VARCHAR(64) NOT NULL,
    operation_id UUID,
    subject_type VARCHAR(64),
    subject_id UUID,
    related_subject_id UUID,
    previous_state VARCHAR(96),
    new_state VARCHAR(96),
    outcome VARCHAR(24) NOT NULL CHECK (outcome IN
        ('SUCCESS', 'FAILURE', 'DENIED', 'REJECTED', 'UNAVAILABLE')),
    reason_code VARCHAR(96),
    result_code VARCHAR(96),
    CHECK ((actor_type = 'USER' AND actor_user_id IS NOT NULL)
        OR (actor_type IN ('SYSTEM', 'ANONYMOUS') AND actor_user_id IS NULL)),
    CHECK ((subject_id IS NULL AND related_subject_id IS NULL) OR subject_type IS NOT NULL)
);

CREATE INDEX idx_audit_events_type_time ON audit_events(event_type, occurred_at DESC);
CREATE INDEX idx_audit_events_actor_time ON audit_events(actor_user_id, occurred_at DESC)
    WHERE actor_user_id IS NOT NULL;
CREATE INDEX idx_audit_events_time ON audit_events(occurred_at DESC);
CREATE INDEX idx_audit_events_correlation ON audit_events(correlation_id, occurred_at DESC);
CREATE INDEX idx_audit_events_request ON audit_events(request_id, occurred_at DESC)
    WHERE request_id IS NOT NULL;
CREATE INDEX idx_audit_events_operation ON audit_events(operation_id, occurred_at DESC)
    WHERE operation_id IS NOT NULL;

-- Preserve existing identity authorization history in the canonical audit store.
INSERT INTO audit_events(
    event_id, event_type, occurred_at, actor_type, actor_user_id, source, request_id, correlation_id,
    subject_type, subject_id, related_subject_id, new_state, outcome, result_code)
SELECT md5('legacy_identity_authorization:' || id::text)::uuid,
       'IDENTITY.AUTHORIZATION.' || action, occurred_at, 'USER', actor_user_id, 'IDENTITY', trace_id,
       COALESCE(trace_id, id::text),
       CASE WHEN target_user_id IS NOT NULL THEN 'IDENTITY_USER'
            WHEN role_id IS NOT NULL THEN 'IDENTITY_ROLE' ELSE 'IDENTITY_PERMISSION' END,
       COALESCE(target_user_id, role_id, permission_id),
       CASE WHEN action = 'USER_ROLE_ASSIGNED' THEN role_id
            WHEN action = 'ROLE_PERMISSION_GRANTED' THEN permission_id ELSE NULL END,
       CASE WHEN action = 'USER_ACTIVATED' THEN 'ACTIVE' ELSE NULL END,
       'SUCCESS', action
FROM identity_authorization_audit;

-- Preserve status transitions and their reason without retaining free-form text.
INSERT INTO audit_events(
    event_id, event_type, occurred_at, actor_type, actor_user_id, source, request_id, correlation_id,
    operation_id, subject_type, subject_id, previous_state, new_state, outcome, reason_code, result_code)
SELECT md5('legacy_identity_lifecycle:' || id::text)::uuid,
       'IDENTITY.USER_STATUS_CHANGED', occurred_at, 'USER', actor_user_id, 'IDENTITY', trace_id,
       COALESCE(trace_id, id::text), target_user_id, 'IDENTITY_USER', target_user_id,
       previous_status, new_status, 'SUCCESS', reason_code, new_status
FROM identity_user_lifecycle_audit;

-- Preserve KYC event codes, state transitions, and identifiers, never document contents.
INSERT INTO audit_events(
    event_id, event_type, occurred_at, actor_type, actor_user_id, source, request_id, correlation_id,
    operation_id, subject_type, subject_id, related_subject_id, previous_state, new_state,
    outcome, reason_code, result_code)
SELECT md5('legacy_kyc:' || id::text)::uuid,
       'KYC.' || event_code, occurred_at, 'USER', actor_user_id, 'KYC', trace_id,
       COALESCE(trace_id, id::text), case_id,
       CASE WHEN document_id IS NULL THEN 'KYC_CASE' ELSE 'KYC_DOCUMENT' END,
       COALESCE(document_id, case_id),
       CASE WHEN document_id IS NULL THEN NULL ELSE case_id END,
       previous_state, new_state,
       CASE WHEN event_code LIKE '%UNAVAILABLE%' THEN 'UNAVAILABLE'
            WHEN event_code IN ('MALWARE_DETECTED', 'REVIEW_DECLINED') THEN 'REJECTED'
            ELSE 'SUCCESS' END,
       reason_code, event_code
FROM kyc_audit_events;

-- The permission is registered but intentionally not granted to any role.
INSERT INTO identity_permissions(id, code)
VALUES (md5('permission:audit:events:read')::uuid, 'audit:events:read')
ON CONFLICT (code) DO NOTHING;

CREATE FUNCTION reject_audit_event_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_events is append-only' USING ERRCODE = '55000';
    RETURN NULL;
END;
$$;

CREATE TRIGGER audit_events_reject_update_delete
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION reject_audit_event_mutation();

CREATE TRIGGER audit_events_reject_truncate
    BEFORE TRUNCATE ON audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_audit_event_mutation();
