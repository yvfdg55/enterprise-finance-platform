ALTER TABLE customer_accounts
    ADD COLUMN opening_branch_id UUID REFERENCES bank_branches(branch_id) ON DELETE RESTRICT,
    ADD COLUMN current_branch_id UUID REFERENCES bank_branches(branch_id) ON DELETE RESTRICT;

ALTER TABLE customer_accounts
    ADD CONSTRAINT customer_accounts_branch_pair_ck
    CHECK ((opening_branch_id IS NULL AND current_branch_id IS NULL)
        OR (opening_branch_id IS NOT NULL AND current_branch_id IS NOT NULL));

CREATE INDEX idx_customer_accounts_current_branch
    ON customer_accounts(current_branch_id, status, account_id);

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:branch:change')::uuid, 'accounts:branch:change')
ON CONFLICT (code) DO NOTHING;

CREATE FUNCTION customer_account_branch_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF (NEW.opening_branch_id IS NULL) <> (NEW.current_branch_id IS NULL)
           OR (NEW.opening_branch_id IS NOT NULL AND NEW.opening_branch_id <> NEW.current_branch_id)
           OR (NEW.opening_branch_id IS NOT NULL AND NOT EXISTS (
                SELECT 1 FROM bank_branches b
                WHERE b.branch_id = NEW.opening_branch_id AND b.status = 'ACTIVE'
           )) THEN
            RAISE EXCEPTION 'A new customer account requires one active opening branch as both opening and current branch'
                USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.opening_branch_id IS DISTINCT FROM OLD.opening_branch_id THEN
        RAISE EXCEPTION 'Customer account opening branch is immutable'
            USING ERRCODE = '55000';
    END IF;

    IF NEW.current_branch_id IS DISTINCT FROM OLD.current_branch_id THEN
        IF COALESCE(current_setting('app.account_branch_change_authorized', true), '') <> 'true'
           OR NEW.current_branch_id IS NULL
           OR NEW.status IS DISTINCT FROM OLD.status
           OR NOT EXISTS (
                SELECT 1 FROM bank_branches b
                WHERE b.branch_id = NEW.current_branch_id AND b.status = 'ACTIVE'
           ) THEN
            RAISE EXCEPTION 'Customer account branch changes require an explicit authorized operation and an active branch'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_account_branch_guard_trigger
    BEFORE INSERT OR UPDATE OF opening_branch_id, current_branch_id ON customer_accounts
    FOR EACH ROW EXECUTE FUNCTION customer_account_branch_guard();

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
