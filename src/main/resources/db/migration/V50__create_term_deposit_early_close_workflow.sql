INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:deposits:close:approve')::uuid, 'deposits:close:approve')
ON CONFLICT (code) DO NOTHING;

INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes, enabled)
VALUES (
    md5('workflow-policy:TERM_DEPOSIT_EARLY_CLOSE')::uuid,
    'TERM_DEPOSIT_EARLY_CLOSE', 'TERM_DEPOSIT_EARLY_CLOSE', 'TERM_DEPOSIT',
    'deposits:close:own', 1440, TRUE)
ON CONFLICT (policy_code) DO NOTHING;

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
VALUES (md5('workflow-policy:TERM_DEPOSIT_EARLY_CLOSE')::uuid, 1, 'deposits:close:approve')
ON CONFLICT (policy_id, step_order) DO NOTHING;
