-- Product assignment is a one-time, pre-activation operation; historical NULL links remain valid.
INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:product:assign')::uuid, 'accounts:product:assign');

CREATE OR REPLACE FUNCTION customer_account_product_link_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.product_id IS NOT NULL
       OR NEW.product_id IS NULL
       OR OLD.status <> 'PENDING_ACTIVATION'
       OR NEW.status <> 'PENDING_ACTIVATION'
       OR NOT EXISTS (
            SELECT 1
            FROM account_products p
            JOIN account_product_currencies c ON c.product_id = p.product_id
            WHERE p.product_id = NEW.product_id
              AND p.status = 'ACTIVE'
              AND c.currency_code = NEW.base_currency
       ) THEN
        RAISE EXCEPTION 'Customer account product link is invalid'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_account_product_link_guard_trigger
    BEFORE UPDATE OF product_id ON customer_accounts
    FOR EACH ROW EXECUTE FUNCTION customer_account_product_link_guard();

CREATE OR REPLACE FUNCTION customer_account_status_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    expected_action VARCHAR(16);
BEGIN
    IF NEW.account_id IS DISTINCT FROM OLD.account_id
       OR NEW.account_number IS DISTINCT FROM OLD.account_number
       OR NEW.customer_profile_id IS DISTINCT FROM OLD.customer_profile_id
       OR NEW.account_type IS DISTINCT FROM OLD.account_type
       OR NEW.base_currency IS DISTINCT FROM OLD.base_currency
       OR NEW.ledger_control_account_id IS DISTINCT FROM OLD.ledger_control_account_id
       OR NEW.open_workflow_request_id IS DISTINCT FROM OLD.open_workflow_request_id
       OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at
       OR NEW.status IS NOT DISTINCT FROM OLD.status
       OR NEW.last_workflow_request_id IS NOT DISTINCT FROM OLD.last_workflow_request_id THEN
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
           AND NEW.last_workflow_request_id IS NOT DISTINCT FROM OLD.last_workflow_request_id THEN
            NEW.updated_at := CURRENT_TIMESTAMP;
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'Customer account fields are immutable except for approved state transitions'
            USING ERRCODE = '55000';
    END IF;

    expected_action := CASE
        WHEN OLD.status = 'PENDING_ACTIVATION' AND NEW.status = 'ACTIVE' THEN 'ACTIVATE'
        WHEN OLD.status = 'ACTIVE' AND NEW.status = 'FROZEN' THEN 'FREEZE'
        WHEN OLD.status = 'FROZEN' AND NEW.status = 'ACTIVE' THEN 'REACTIVATE'
        WHEN OLD.status IN ('PENDING_ACTIVATION', 'ACTIVE', 'FROZEN') AND NEW.status = 'CLOSED' THEN 'CLOSE'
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
