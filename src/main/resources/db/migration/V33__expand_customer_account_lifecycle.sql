ALTER TABLE customer_accounts
    DROP CONSTRAINT IF EXISTS customer_accounts_status_check,
    ADD CONSTRAINT customer_accounts_status_check
        CHECK (status IN ('PENDING_ACTIVATION', 'ACTIVE', 'FROZEN', 'DORMANT', 'BLOCKED', 'CLOSED'));

ALTER TABLE customer_account_workflow_actions
    DROP CONSTRAINT IF EXISTS customer_account_workflow_actions_action_type_check,
    ADD CONSTRAINT customer_account_workflow_actions_action_type_check
        CHECK (action_type IN ('ACTIVATE', 'FREEZE', 'REACTIVATE', 'DORMANT', 'BLOCK', 'UNBLOCK', 'CLOSE'));

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:dormant')::uuid, 'accounts:dormant'),
    (md5('permission:accounts:block')::uuid, 'accounts:block'),
    (md5('permission:accounts:unblock')::uuid, 'accounts:unblock')
ON CONFLICT (code) DO NOTHING;

INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes, enabled)
VALUES
    (md5('workflow-policy:CUSTOMER_ACCOUNT_DORMANT')::uuid, 'CUSTOMER_ACCOUNT_DORMANT', 'ACCOUNT_DORMANT',
        'CUSTOMER_ACCOUNT', 'accounts:dormant', 1440, TRUE),
    (md5('workflow-policy:CUSTOMER_ACCOUNT_BLOCK')::uuid, 'CUSTOMER_ACCOUNT_BLOCK', 'ACCOUNT_BLOCK',
        'CUSTOMER_ACCOUNT', 'accounts:block', 1440, TRUE),
    (md5('workflow-policy:CUSTOMER_ACCOUNT_UNBLOCK')::uuid, 'CUSTOMER_ACCOUNT_UNBLOCK', 'ACCOUNT_UNBLOCK',
        'CUSTOMER_ACCOUNT', 'accounts:unblock', 1440, TRUE)
ON CONFLICT (policy_code) DO NOTHING;

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
SELECT md5('workflow-policy:' || policy_code)::uuid, 1, 'accounts:approve'
FROM (VALUES ('CUSTOMER_ACCOUNT_DORMANT'), ('CUSTOMER_ACCOUNT_BLOCK'), ('CUSTOMER_ACCOUNT_UNBLOCK')) policies(policy_code)
ON CONFLICT (policy_id, step_order) DO NOTHING;

CREATE OR REPLACE FUNCTION customer_account_status_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    expected_action VARCHAR(16);
BEGIN
    IF NEW.current_branch_id IS DISTINCT FROM OLD.current_branch_id THEN
        IF COALESCE(current_setting('app.account_branch_change_authorized', true), '') <> 'true'
           OR NEW.opening_branch_id IS DISTINCT FROM OLD.opening_branch_id
           OR NEW.account_id IS DISTINCT FROM OLD.account_id
           OR NEW.account_number IS DISTINCT FROM OLD.account_number
           OR NEW.customer_profile_id IS DISTINCT FROM OLD.customer_profile_id
           OR NEW.account_type IS DISTINCT FROM OLD.account_type
           OR NEW.product_id IS DISTINCT FROM OLD.product_id
           OR NEW.base_currency IS DISTINCT FROM OLD.base_currency
           OR NEW.ledger_control_account_id IS DISTINCT FROM OLD.ledger_control_account_id
           OR NEW.status IS DISTINCT FROM OLD.status
           OR NEW.open_workflow_request_id IS DISTINCT FROM OLD.open_workflow_request_id
           OR NEW.last_workflow_request_id IS DISTINCT FROM OLD.last_workflow_request_id
           OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
           OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
            RAISE EXCEPTION 'Customer account fields are immutable except for an authorized current-branch change'
                USING ERRCODE = '55000';
        END IF;
        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    IF NEW.opening_branch_id IS DISTINCT FROM OLD.opening_branch_id
       OR NEW.account_id IS DISTINCT FROM OLD.account_id
       OR NEW.account_number IS DISTINCT FROM OLD.account_number
       OR NEW.customer_profile_id IS DISTINCT FROM OLD.customer_profile_id
       OR NEW.account_type IS DISTINCT FROM OLD.account_type
       OR NEW.base_currency IS DISTINCT FROM OLD.base_currency
       OR NEW.ledger_control_account_id IS DISTINCT FROM OLD.ledger_control_account_id
       OR NEW.open_workflow_request_id IS DISTINCT FROM OLD.open_workflow_request_id
       OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at
       OR NEW.status IS NOT DISTINCT FROM OLD.status THEN
        IF NEW.product_id IS DISTINCT FROM OLD.product_id
           AND NEW.account_id IS NOT DISTINCT FROM OLD.account_id
           AND NEW.account_number IS NOT DISTINCT FROM OLD.account_number
           AND NEW.customer_profile_id IS NOT DISTINCT FROM OLD.customer_profile_id
           AND NEW.account_type IS NOT DISTINCT FROM OLD.account_type
           AND NEW.base_currency IS NOT DISTINCT FROM OLD.base_currency
           AND NEW.ledger_control_account_id IS NOT DISTINCT FROM OLD.ledger_control_account_id
           AND NEW.open_workflow_request_id IS NOT DISTINCT FROM OLD.open_workflow_request_id
           AND NEW.created_by_user_id IS NOT DISTINCT FROM OLD.created_by_user_id
           AND NEW.created_at IS NOT DISTINCT FROM OLD.created_at
           AND NEW.status IS NOT DISTINCT FROM OLD.status
           AND NEW.last_workflow_request_id IS NOT DISTINCT FROM OLD.last_workflow_request_id
           AND NEW.opening_branch_id IS NOT DISTINCT FROM OLD.opening_branch_id
           AND NEW.current_branch_id IS NOT DISTINCT FROM OLD.current_branch_id THEN
            NEW.updated_at := CURRENT_TIMESTAMP;
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'Customer account fields are immutable except for approved state transitions'
            USING ERRCODE = '55000';
    END IF;

    expected_action := CASE
        WHEN OLD.status = 'PENDING_ACTIVATION' AND NEW.status = 'ACTIVE' THEN 'ACTIVATE'
        WHEN OLD.status = 'ACTIVE' AND NEW.status = 'FROZEN' THEN 'FREEZE'
        WHEN OLD.status IN ('FROZEN', 'DORMANT') AND NEW.status = 'ACTIVE' THEN 'REACTIVATE'
        WHEN OLD.status = 'ACTIVE' AND NEW.status = 'DORMANT' THEN 'DORMANT'
        WHEN OLD.status IN ('ACTIVE', 'FROZEN', 'DORMANT') AND NEW.status = 'BLOCKED' THEN 'BLOCK'
        WHEN OLD.status = 'BLOCKED' AND NEW.status = 'ACTIVE' THEN 'UNBLOCK'
        WHEN OLD.status IN ('PENDING_ACTIVATION', 'ACTIVE', 'FROZEN', 'DORMANT', 'BLOCKED')
             AND NEW.status = 'CLOSED' THEN 'CLOSE'
        ELSE NULL
    END;
    IF expected_action IS NULL
       OR NOT EXISTS (
            SELECT 1 FROM customer_account_workflow_actions a
            WHERE a.workflow_request_id = NEW.last_workflow_request_id
              AND a.account_id = NEW.account_id
              AND a.action_type = expected_action
       ) THEN
        RAISE EXCEPTION 'Customer account status transition is invalid or lacks an approved workflow action'
            USING ERRCODE = '23514';
    END IF;
    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION customer_account_workflow_action_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    current_status VARCHAR(24);
    expected_request_type VARCHAR(32);
BEGIN
    SELECT status INTO current_status FROM customer_accounts
    WHERE account_id = NEW.account_id FOR UPDATE;
    IF current_status IS NULL THEN
        RAISE EXCEPTION 'Customer account is missing for workflow action' USING ERRCODE = '23503';
    END IF;
    expected_request_type := CASE NEW.action_type
        WHEN 'ACTIVATE' THEN 'ACCOUNT_ACTIVATE'
        WHEN 'FREEZE' THEN 'ACCOUNT_FREEZE'
        WHEN 'REACTIVATE' THEN 'ACCOUNT_REACTIVATE'
        WHEN 'DORMANT' THEN 'ACCOUNT_DORMANT'
        WHEN 'BLOCK' THEN 'ACCOUNT_BLOCK'
        WHEN 'UNBLOCK' THEN 'ACCOUNT_UNBLOCK'
        WHEN 'CLOSE' THEN 'ACCOUNT_CLOSE'
    END;
    IF NOT EXISTS (
            SELECT 1 FROM workflow_requests w
            WHERE w.request_id = NEW.workflow_request_id
              AND w.request_type = expected_request_type
              AND w.resource_type = 'CUSTOMER_ACCOUNT'
              AND w.resource_id = NEW.account_id
              AND w.status = 'APPROVED'
       ) THEN
        RAISE EXCEPTION 'Approved workflow request does not authorize this account action'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
