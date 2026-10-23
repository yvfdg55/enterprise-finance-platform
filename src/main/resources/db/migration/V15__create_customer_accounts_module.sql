CREATE SEQUENCE customer_account_number_seq START WITH 1 INCREMENT BY 1 MINVALUE 1 MAXVALUE 999999999999 NO CYCLE;

-- Account records and balances are treated as highly sensitive data until the platform's
-- approved retention and access policies are configured by authorized reviewers.
INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition) VALUES
    ('CUSTOMER_ACCOUNT', 'CONFIDENTIAL', TRUE),
    ('CUSTOMER_ACCOUNT_BALANCE', 'HIGHLY_SENSITIVE', TRUE)
ON CONFLICT (category_code) DO NOTHING;

INSERT INTO privacy_retention_policies(
    policy_id, category_code, version, status, retention_mode, retention_days, disposition_action)
SELECT md5('privacy-unconfigured:' || category_code)::uuid, category_code, 0,
       'UNCONFIGURED', 'UNCONFIGURED', NULL, 'MANUAL_REVIEW'
FROM privacy_data_categories
WHERE category_code IN ('CUSTOMER_ACCOUNT', 'CUSTOMER_ACCOUNT_BALANCE')
ON CONFLICT (category_code, version) DO NOTHING;

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:open')::uuid, 'accounts:open'),
    (md5('permission:accounts:activate')::uuid, 'accounts:activate'),
    (md5('permission:accounts:freeze')::uuid, 'accounts:freeze'),
    (md5('permission:accounts:reactivate')::uuid, 'accounts:reactivate'),
    (md5('permission:accounts:close')::uuid, 'accounts:close'),
    (md5('permission:accounts:read:own')::uuid, 'accounts:read:own'),
    (md5('permission:accounts:read:any')::uuid, 'accounts:read:any'),
    (md5('permission:accounts:balance:read:own')::uuid, 'accounts:balance:read:own'),
    (md5('permission:accounts:balance:read:any')::uuid, 'accounts:balance:read:any'),
    (md5('permission:accounts:ledger-mappings:manage')::uuid, 'accounts:ledger-mappings:manage'),
    (md5('permission:accounts:approve')::uuid, 'accounts:approve')
ON CONFLICT (code) DO NOTHING;

INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes, enabled)
VALUES
    (md5('workflow-policy:CUSTOMER_ACCOUNT_OPEN')::uuid, 'CUSTOMER_ACCOUNT_OPEN', 'ACCOUNT_OPEN',
        'CUSTOMER_PROFILE', 'accounts:open', 1440, TRUE),
    (md5('workflow-policy:CUSTOMER_ACCOUNT_ACTIVATE')::uuid, 'CUSTOMER_ACCOUNT_ACTIVATE', 'ACCOUNT_ACTIVATE',
        'CUSTOMER_ACCOUNT', 'accounts:activate', 1440, TRUE),
    (md5('workflow-policy:CUSTOMER_ACCOUNT_FREEZE')::uuid, 'CUSTOMER_ACCOUNT_FREEZE', 'ACCOUNT_FREEZE',
        'CUSTOMER_ACCOUNT', 'accounts:freeze', 1440, TRUE),
    (md5('workflow-policy:CUSTOMER_ACCOUNT_REACTIVATE')::uuid, 'CUSTOMER_ACCOUNT_REACTIVATE', 'ACCOUNT_REACTIVATE',
        'CUSTOMER_ACCOUNT', 'accounts:reactivate', 1440, TRUE),
    (md5('workflow-policy:CUSTOMER_ACCOUNT_CLOSE')::uuid, 'CUSTOMER_ACCOUNT_CLOSE', 'ACCOUNT_CLOSE',
        'CUSTOMER_ACCOUNT', 'accounts:close', 1440, TRUE)
ON CONFLICT (policy_code) DO NOTHING;

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
SELECT md5('workflow-policy:' || policy_code)::uuid, 1, 'accounts:approve'
FROM (VALUES ('CUSTOMER_ACCOUNT_OPEN'), ('CUSTOMER_ACCOUNT_ACTIVATE'),
             ('CUSTOMER_ACCOUNT_FREEZE'), ('CUSTOMER_ACCOUNT_REACTIVATE'), ('CUSTOMER_ACCOUNT_CLOSE')) policies(policy_code)
ON CONFLICT (policy_id, step_order) DO NOTHING;

CREATE TABLE customer_account_ledger_mappings (
    account_type VARCHAR(16) NOT NULL CHECK (account_type IN ('INDIVIDUAL', 'COMPANY')),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    ledger_control_account_id UUID NOT NULL REFERENCES ledger_accounts(account_id) ON DELETE RESTRICT,
    configured_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    configured_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_type, currency_code),
    UNIQUE (ledger_control_account_id, currency_code)
);

CREATE FUNCTION customer_account_mapping_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account ledger mappings are immutable after configuration'
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_account_mapping_no_update_delete
    BEFORE UPDATE OR DELETE ON customer_account_ledger_mappings
    FOR EACH ROW EXECUTE FUNCTION customer_account_mapping_immutable();

CREATE TABLE customer_accounts (
    account_id UUID PRIMARY KEY,
    account_number VARCHAR(14) NOT NULL UNIQUE CHECK (account_number ~ '^AC[0-9]{12}$'),
    customer_profile_id UUID NOT NULL REFERENCES customer_profiles(id) ON DELETE RESTRICT,
    account_type VARCHAR(16) NOT NULL CHECK (account_type IN ('INDIVIDUAL', 'COMPANY')),
    base_currency VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    ledger_control_account_id UUID NOT NULL REFERENCES ledger_accounts(account_id) ON DELETE RESTRICT,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING_ACTIVATION'
        CHECK (status IN ('PENDING_ACTIVATION', 'ACTIVE', 'FROZEN', 'CLOSED')),
    open_workflow_request_id UUID NOT NULL UNIQUE REFERENCES workflow_requests(request_id) ON DELETE RESTRICT,
    last_workflow_request_id UUID NOT NULL REFERENCES workflow_requests(request_id) ON DELETE RESTRICT,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_customer_accounts_profile_created
    ON customer_accounts(customer_profile_id, created_at DESC);
CREATE INDEX idx_customer_accounts_status_updated
    ON customer_accounts(status, updated_at DESC);
CREATE INDEX idx_customer_accounts_control_currency
    ON customer_accounts(ledger_control_account_id, base_currency);

CREATE TABLE customer_account_workflow_actions (
    workflow_request_id UUID PRIMARY KEY REFERENCES workflow_requests(request_id) ON DELETE RESTRICT,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    action_type VARCHAR(16) NOT NULL CHECK (action_type IN ('ACTIVATE', 'FREEZE', 'REACTIVATE', 'CLOSE')),
    applied_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_customer_account_actions_account ON customer_account_workflow_actions(account_id, applied_at);

CREATE FUNCTION customer_account_workflow_action_guard() RETURNS trigger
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
        WHEN 'CLOSE' THEN 'ACCOUNT_CLOSE'
    END;
    IF (NEW.action_type = 'ACTIVATE' AND current_status <> 'PENDING_ACTIVATION')
       OR (NEW.action_type = 'FREEZE' AND current_status <> 'ACTIVE')
       OR (NEW.action_type = 'REACTIVATE' AND current_status <> 'FROZEN')
       OR (NEW.action_type = 'CLOSE' AND current_status NOT IN ('PENDING_ACTIVATION', 'ACTIVE', 'FROZEN'))
       OR NOT EXISTS (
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

CREATE TRIGGER customer_account_action_approval_guard
    BEFORE INSERT ON customer_account_workflow_actions
    FOR EACH ROW EXECUTE FUNCTION customer_account_workflow_action_guard();

CREATE FUNCTION customer_account_action_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account workflow action history is append-only' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_account_actions_no_update_delete
    BEFORE UPDATE OR DELETE ON customer_account_workflow_actions
    FOR EACH ROW EXECUTE FUNCTION customer_account_action_immutable();

CREATE TABLE customer_account_ledger_movements (
    movement_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    ledger_entry_id UUID NOT NULL UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    reversal_of_movement_id UUID UNIQUE REFERENCES customer_account_ledger_movements(movement_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    side VARCHAR(8) NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    amount NUMERIC NOT NULL CHECK (amount > 0 AND amount < 1000000000000000000000000000000 AND amount = round(amount, 8)),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (reversal_of_movement_id IS NULL OR reversal_of_movement_id <> movement_id)
);

CREATE INDEX idx_customer_account_movements_account_created
    ON customer_account_ledger_movements(account_id, created_at, movement_id);
CREATE INDEX idx_customer_account_movements_currency ON customer_account_ledger_movements(currency_code, account_id);

CREATE VIEW customer_account_accounting_balances AS
SELECT account_id, currency_code,
       COALESCE(SUM(CASE WHEN side = 'CREDIT' THEN amount ELSE -amount END), 0) AS accounting_balance
FROM customer_account_ledger_movements
GROUP BY account_id, currency_code;

CREATE FUNCTION customer_account_insert_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status <> 'PENDING_ACTIVATION' OR NEW.last_workflow_request_id <> NEW.open_workflow_request_id
       OR NOT EXISTS (
            SELECT 1 FROM workflow_requests w
            WHERE w.request_id = NEW.open_workflow_request_id
              AND w.request_type = 'ACCOUNT_OPEN'
              AND w.resource_type = 'CUSTOMER_PROFILE'
              AND w.resource_id = NEW.customer_profile_id
              AND w.status = 'APPROVED'
       )
       OR NOT EXISTS (
            SELECT 1 FROM customer_profiles p JOIN identity_users u ON u.id = p.identity_user_id
            WHERE p.id = NEW.customer_profile_id AND p.customer_type = NEW.account_type AND u.status = 'ACTIVE'
       )
       OR NOT EXISTS (
            SELECT 1 FROM customer_account_ledger_mappings m
            WHERE m.account_type = NEW.account_type AND m.currency_code = NEW.base_currency
              AND m.ledger_control_account_id = NEW.ledger_control_account_id
       ) THEN
        RAISE EXCEPTION 'Customer account is missing an eligible profile, approved opening, or ledger mapping'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_account_open_guard
    BEFORE INSERT ON customer_accounts
    FOR EACH ROW EXECUTE FUNCTION customer_account_insert_guard();

CREATE FUNCTION customer_account_status_guard() RETURNS trigger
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

CREATE TRIGGER customer_account_status_transition_guard
    BEFORE UPDATE ON customer_accounts
    FOR EACH ROW EXECUTE FUNCTION customer_account_status_guard();

CREATE FUNCTION customer_account_delete_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account records are closed, not deleted' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_accounts_no_delete
    BEFORE DELETE ON customer_accounts
    FOR EACH ROW EXECUTE FUNCTION customer_account_delete_guard();

CREATE FUNCTION customer_account_ledger_movement_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    account_row customer_accounts%ROWTYPE;
    original_movement customer_account_ledger_movements%ROWTYPE;
    entry_row ledger_journal_entries%ROWTYPE;
    line_count INTEGER;
    line_side VARCHAR(8);
    line_amount NUMERIC;
BEGIN
    SELECT * INTO account_row FROM customer_accounts WHERE account_id = NEW.account_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Customer account does not exist for ledger movement' USING ERRCODE = '23503';
    END IF;
    SELECT * INTO entry_row FROM ledger_journal_entries WHERE entry_id = NEW.ledger_entry_id;
    IF NOT FOUND OR entry_row.status NOT IN ('POSTED', 'REVERSED') OR entry_row.currency_code <> account_row.base_currency
       OR NEW.currency_code <> account_row.base_currency THEN
        RAISE EXCEPTION 'Ledger movement must reference a posted entry in the account base currency'
            USING ERRCODE = '23514';
    END IF;

    SELECT COUNT(*), MIN(l.side), MIN(l.amount)
      INTO line_count, line_side, line_amount
    FROM ledger_journal_lines l
    WHERE l.entry_id = NEW.ledger_entry_id AND l.account_id = account_row.ledger_control_account_id;
    IF line_count <> 1 OR line_side <> NEW.side OR line_amount <> NEW.amount THEN
        RAISE EXCEPTION 'Subledger movement must equal exactly one control-account line'
            USING ERRCODE = '23514';
    END IF;

    IF NEW.reversal_of_movement_id IS NULL THEN
        IF entry_row.status <> 'POSTED' OR entry_row.source_code <> 'CUSTOMER_ACCOUNT'
           OR entry_row.source_id <> NEW.account_id OR entry_row.reversal_of_entry_id IS NOT NULL
           OR account_row.status <> 'ACTIVE' THEN
            RAISE EXCEPTION 'Customer-account ledger posting is not eligible for subledger linking'
                USING ERRCODE = '23514';
        END IF;
    ELSE
        SELECT * INTO original_movement FROM customer_account_ledger_movements
        WHERE movement_id = NEW.reversal_of_movement_id;
        IF NOT FOUND OR original_movement.account_id <> NEW.account_id
           OR original_movement.currency_code <> NEW.currency_code
           OR original_movement.amount <> NEW.amount
           OR original_movement.side = NEW.side
           OR entry_row.status <> 'POSTED'
           OR entry_row.source_code <> 'LEDGER_REVERSAL'
           OR entry_row.source_id <> original_movement.ledger_entry_id
           OR entry_row.reversal_of_entry_id <> original_movement.ledger_entry_id
           OR account_row.status = 'CLOSED' THEN
            RAISE EXCEPTION 'Ledger reversal does not match the linked customer-account movement'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_account_ledger_movement_insert_guard
    BEFORE INSERT ON customer_account_ledger_movements
    FOR EACH ROW EXECUTE FUNCTION customer_account_ledger_movement_guard();

CREATE FUNCTION customer_account_ledger_movement_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account ledger movements are append-only and cannot be truncated'
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_account_movements_no_update_delete
    BEFORE UPDATE OR DELETE ON customer_account_ledger_movements
    FOR EACH ROW EXECUTE FUNCTION customer_account_ledger_movement_immutable();

CREATE FUNCTION customer_accounts_reject_truncate() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account history cannot be truncated' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_accounts_no_truncate
    BEFORE TRUNCATE ON customer_accounts
    FOR EACH STATEMENT EXECUTE FUNCTION customer_accounts_reject_truncate();
CREATE TRIGGER customer_account_actions_no_truncate
    BEFORE TRUNCATE ON customer_account_workflow_actions
    FOR EACH STATEMENT EXECUTE FUNCTION customer_accounts_reject_truncate();
CREATE TRIGGER customer_account_movements_no_truncate
    BEFORE TRUNCATE ON customer_account_ledger_movements
    FOR EACH STATEMENT EXECUTE FUNCTION customer_accounts_reject_truncate();
CREATE TRIGGER customer_account_mappings_no_truncate
    BEFORE TRUNCATE ON customer_account_ledger_mappings
    FOR EACH STATEMENT EXECUTE FUNCTION customer_accounts_reject_truncate();
