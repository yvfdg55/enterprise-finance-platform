INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:balance:reserve:own')::uuid, 'accounts:balance:reserve:own'),
    (md5('permission:accounts:balance:reserve:any')::uuid, 'accounts:balance:reserve:any'),
    (md5('permission:accounts:balance:reservation:release:own')::uuid, 'accounts:balance:reservation:release:own'),
    (md5('permission:accounts:balance:reservation:release:any')::uuid, 'accounts:balance:reservation:release:any'),
    (md5('permission:accounts:balance:reservation:capture:any')::uuid, 'accounts:balance:reservation:capture:any'),
    (md5('permission:accounts:balance-policy:manage')::uuid, 'accounts:balance-policy:manage')
ON CONFLICT (code) DO NOTHING;

INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes, enabled)
VALUES (
    md5('workflow-policy:CUSTOMER_ACCOUNT_BALANCE_POLICY')::uuid,
    'CUSTOMER_ACCOUNT_BALANCE_POLICY', 'ACCOUNT_BALANCE_POLICY_CHANGE', 'CUSTOMER_ACCOUNT',
    'accounts:balance-policy:manage', 1440, TRUE)
ON CONFLICT (policy_code) DO NOTHING;

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
VALUES (md5('workflow-policy:CUSTOMER_ACCOUNT_BALANCE_POLICY')::uuid, 1, 'accounts:approve')
ON CONFLICT (policy_id, step_order) DO NOTHING;

CREATE TABLE customer_account_balance_policy_versions (
    policy_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    version INTEGER NOT NULL CHECK (version > 0),
    negative_balance_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    overdraft_limit NUMERIC(38, 8) NOT NULL DEFAULT 0
        CHECK (overdraft_limit >= 0 AND overdraft_limit < 1000000000000000000000000000000
            AND overdraft_limit = round(overdraft_limit, 8)),
    workflow_request_id UUID UNIQUE REFERENCES workflow_requests(request_id) ON DELETE RESTRICT,
    configured_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (account_id, version),
    UNIQUE (policy_id, account_id),
    CHECK (negative_balance_allowed OR overdraft_limit = 0),
    CHECK ((version = 1 AND workflow_request_id IS NULL) OR (version > 1 AND workflow_request_id IS NOT NULL))
);

CREATE TABLE customer_account_balance_policy_heads (
    account_id UUID PRIMARY KEY REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    policy_id UUID NOT NULL UNIQUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (policy_id, account_id)
        REFERENCES customer_account_balance_policy_versions(policy_id, account_id) ON DELETE RESTRICT
);

CREATE FUNCTION customer_account_balance_policy_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account balance policy versions are immutable' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_account_balance_policy_versions_no_update_delete
    BEFORE UPDATE OR DELETE ON customer_account_balance_policy_versions
    FOR EACH ROW EXECUTE FUNCTION customer_account_balance_policy_immutable();

CREATE FUNCTION customer_account_balance_policy_head_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    next_version INTEGER;
    next_request UUID;
    current_version INTEGER;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Customer account balance policy heads cannot be deleted' USING ERRCODE = '55000';
    END IF;
    SELECT version, workflow_request_id INTO next_version, next_request
    FROM customer_account_balance_policy_versions
    WHERE policy_id = NEW.policy_id AND account_id = NEW.account_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Balance policy head must reference a policy for the same account' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF next_version <> 1 OR next_request IS NOT NULL THEN
            RAISE EXCEPTION 'Initial balance policy must be version 1 and default to no overdraft' USING ERRCODE = '23514';
        END IF;
    ELSE
        IF NEW.account_id <> OLD.account_id OR NEW.policy_id = OLD.policy_id THEN
            RAISE EXCEPTION 'Balance policy head can only advance to a new policy version' USING ERRCODE = '23514';
        END IF;
        SELECT version INTO current_version
        FROM customer_account_balance_policy_versions WHERE policy_id = OLD.policy_id;
        IF next_version <> current_version + 1 OR next_request IS NULL
           OR NOT EXISTS (
                SELECT 1 FROM workflow_requests w
                WHERE w.request_id = next_request
                  AND w.request_type = 'ACCOUNT_BALANCE_POLICY_CHANGE'
                  AND w.resource_type = 'CUSTOMER_ACCOUNT'
                  AND w.resource_id = NEW.account_id
                  AND w.status = 'APPROVED'
           ) THEN
            RAISE EXCEPTION 'Advancing a balance policy requires its approved workflow request' USING ERRCODE = '23514';
        END IF;
    END IF;
    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_account_balance_policy_head_guard_trigger
    BEFORE INSERT OR UPDATE OR DELETE ON customer_account_balance_policy_heads
    FOR EACH ROW EXECUTE FUNCTION customer_account_balance_policy_head_guard();

CREATE FUNCTION customer_account_balance_policy_head_no_truncate() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account balance policy history cannot be truncated' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER customer_account_balance_policy_versions_no_truncate
    BEFORE TRUNCATE ON customer_account_balance_policy_versions
    FOR EACH STATEMENT EXECUTE FUNCTION customer_account_balance_policy_head_no_truncate();
CREATE TRIGGER customer_account_balance_policy_heads_no_truncate
    BEFORE TRUNCATE ON customer_account_balance_policy_heads
    FOR EACH STATEMENT EXECUTE FUNCTION customer_account_balance_policy_head_no_truncate();

CREATE FUNCTION customer_account_balance_policy_default() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    new_policy_id UUID := gen_random_uuid();
BEGIN
    INSERT INTO customer_account_balance_policy_versions(
        policy_id, account_id, version, negative_balance_allowed, overdraft_limit,
        workflow_request_id, configured_by_user_id)
    VALUES (new_policy_id, NEW.account_id, 1, FALSE, 0, NULL, NEW.created_by_user_id);
    INSERT INTO customer_account_balance_policy_heads(account_id, policy_id)
    VALUES (NEW.account_id, new_policy_id);
    RETURN NEW;
END;
$$;
CREATE TRIGGER customer_account_balance_policy_default_trigger
    AFTER INSERT ON customer_accounts
    FOR EACH ROW EXECUTE FUNCTION customer_account_balance_policy_default();

-- Backfill accounts created before V16 with the same safe default.
INSERT INTO customer_account_balance_policy_versions(
    policy_id, account_id, version, negative_balance_allowed, overdraft_limit,
    workflow_request_id, configured_by_user_id)
SELECT gen_random_uuid(), a.account_id, 1, FALSE, 0, NULL, a.created_by_user_id
FROM customer_accounts a
WHERE NOT EXISTS (
    SELECT 1 FROM customer_account_balance_policy_versions p WHERE p.account_id = a.account_id
);
INSERT INTO customer_account_balance_policy_heads(account_id, policy_id)
SELECT p.account_id, p.policy_id
FROM customer_account_balance_policy_versions p
WHERE p.version = 1
ON CONFLICT (account_id) DO NOTHING;

CREATE TABLE customer_account_balance_reservations (
    reservation_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    amount NUMERIC(38, 8) NOT NULL CHECK (amount > 0 AND amount < 1000000000000000000000000000000
        AND amount = round(amount, 8)),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    source_type VARCHAR(64) NOT NULL CHECK (source_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    source_id UUID NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'RELEASED', 'CAPTURED', 'EXPIRED')),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ,
    released_at TIMESTAMPTZ,
    captured_at TIMESTAMPTZ,
    expired_at TIMESTAMPTZ,
    capture_ledger_entry_id UUID UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    CHECK (expires_at IS NULL OR expires_at > created_at),
    CHECK ((status = 'ACTIVE' AND released_at IS NULL AND captured_at IS NULL AND expired_at IS NULL
                AND capture_ledger_entry_id IS NULL)
        OR (status = 'RELEASED' AND released_at IS NOT NULL AND captured_at IS NULL AND expired_at IS NULL
                AND capture_ledger_entry_id IS NULL)
        OR (status = 'CAPTURED' AND released_at IS NULL AND captured_at IS NOT NULL AND expired_at IS NULL
                AND capture_ledger_entry_id IS NOT NULL)
        OR (status = 'EXPIRED' AND released_at IS NULL AND captured_at IS NULL AND expired_at IS NOT NULL
                AND capture_ledger_entry_id IS NULL))
);

CREATE INDEX idx_balance_reservations_account_active
    ON customer_account_balance_reservations(account_id, expires_at)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_balance_reservations_source
    ON customer_account_balance_reservations(source_type, source_id, created_at DESC);

CREATE TABLE customer_account_balance_idempotency (
    key_hash CHAR(64) PRIMARY KEY CHECK (key_hash ~ '^[0-9a-f]{64}$'),
    operation_type VARCHAR(16) NOT NULL CHECK (operation_type IN ('RESERVE', 'RELEASE', 'CAPTURE')),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    reservation_id UUID REFERENCES customer_account_balance_reservations(reservation_id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (operation_type = 'RESERVE' OR reservation_id IS NOT NULL)
);

CREATE FUNCTION customer_account_balance_idempotency_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Balance idempotency history cannot be deleted' USING ERRCODE = '55000';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF OLD.operation_type <> 'RESERVE' OR OLD.reservation_id IS NOT NULL
           OR NEW.key_hash <> OLD.key_hash OR NEW.operation_type <> OLD.operation_type
           OR NEW.request_hash <> OLD.request_hash OR NEW.created_at <> OLD.created_at
           OR NEW.reservation_id IS NULL THEN
            RAISE EXCEPTION 'Balance idempotency record is immutable after completion' USING ERRCODE = '55000';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER customer_account_balance_idempotency_immutable
    BEFORE UPDATE OR DELETE ON customer_account_balance_idempotency
    FOR EACH ROW EXECUTE FUNCTION customer_account_balance_idempotency_guard();
CREATE TRIGGER customer_account_balance_idempotency_no_truncate
    BEFORE TRUNCATE ON customer_account_balance_idempotency
    FOR EACH STATEMENT EXECUTE FUNCTION customer_account_balance_policy_head_no_truncate();

CREATE FUNCTION customer_account_balance_reservation_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    account_row customer_accounts%ROWTYPE;
    precision_digits SMALLINT;
    line_count INTEGER;
    line_side VARCHAR(8);
    line_amount NUMERIC;
    entry_row ledger_journal_entries%ROWTYPE;
    book_balance NUMERIC;
    subledger_balance NUMERIC;
    general_ledger_balance NUMERIC;
    active_holds NUMERIC;
    allowed_overdraft NUMERIC;
BEGIN
    SELECT * INTO account_row FROM customer_accounts WHERE account_id = NEW.account_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Balance reservation account does not exist' USING ERRCODE = '23503';
    END IF;
    IF TG_OP = 'INSERT' THEN
        SELECT fraction_digits INTO precision_digits FROM ledger_currency_policies
        WHERE currency_code = account_row.base_currency;
        IF account_row.status <> 'ACTIVE' OR NEW.status <> 'ACTIVE'
           OR NEW.currency_code <> account_row.base_currency
           OR NEW.amount <> round(NEW.amount, precision_digits)
           OR NOT EXISTS (SELECT 1 FROM customer_account_balance_policy_heads h
                          WHERE h.account_id = NEW.account_id) THEN
            RAISE EXCEPTION 'Balance reservation requires an active account, matching currency, and configured policy'
                USING ERRCODE = '23514';
        END IF;
        SELECT p.overdraft_limit INTO allowed_overdraft
        FROM customer_account_balance_policy_heads h
        JOIN customer_account_balance_policy_versions p ON p.policy_id = h.policy_id
        WHERE h.account_id = NEW.account_id;
        SELECT COALESCE(SUM(CASE WHEN side = 'CREDIT' THEN amount ELSE -amount END), 0)
          INTO book_balance FROM customer_account_ledger_movements
        WHERE account_id = NEW.account_id AND currency_code = NEW.currency_code;
        SELECT COALESCE(SUM(amount), 0) INTO active_holds
        FROM customer_account_balance_reservations
        WHERE account_id = NEW.account_id AND currency_code = NEW.currency_code
          AND status = 'ACTIVE' AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP);
        SELECT COALESCE(SUM(CASE WHEN m.side = 'CREDIT' THEN m.amount ELSE -m.amount END), 0)
          INTO subledger_balance
        FROM customer_account_ledger_movements m
        JOIN customer_accounts a ON a.account_id = m.account_id
        WHERE a.ledger_control_account_id = account_row.ledger_control_account_id
          AND m.currency_code = NEW.currency_code;
        SELECT COALESCE(SUM(CASE WHEN l.side = 'CREDIT' THEN l.amount ELSE -l.amount END), 0)
          INTO general_ledger_balance
        FROM ledger_journal_lines l
        JOIN ledger_journal_entries e ON e.entry_id = l.entry_id
        WHERE l.account_id = account_row.ledger_control_account_id AND l.currency_code = NEW.currency_code
          AND e.status IN ('POSTED', 'REVERSED');
        IF subledger_balance <> general_ledger_balance THEN
            RAISE EXCEPTION 'Customer subledger is not reconciled with the general ledger' USING ERRCODE = '23514';
        END IF;
        IF book_balance + allowed_overdraft - active_holds - NEW.amount < 0 THEN
            RAISE EXCEPTION 'Reservation exceeds the account available-balance floor' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.reservation_id <> OLD.reservation_id OR NEW.account_id <> OLD.account_id
       OR NEW.amount <> OLD.amount OR NEW.currency_code <> OLD.currency_code
       OR NEW.reason_code <> OLD.reason_code OR NEW.source_type <> OLD.source_type
       OR NEW.source_id <> OLD.source_id OR NEW.created_by_user_id <> OLD.created_by_user_id
       OR NEW.created_at <> OLD.created_at OR NEW.expires_at IS DISTINCT FROM OLD.expires_at
       OR OLD.status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'Balance reservation identity is immutable and terminal states cannot transition'
            USING ERRCODE = '55000';
    END IF;
    IF NEW.status = 'RELEASED' THEN
        IF NEW.released_at IS NULL OR NEW.captured_at IS NOT NULL OR NEW.expired_at IS NOT NULL
           OR NEW.capture_ledger_entry_id IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid reservation release transition' USING ERRCODE = '23514';
        END IF;
    ELSIF NEW.status = 'EXPIRED' THEN
        IF OLD.expires_at IS NULL OR OLD.expires_at > CURRENT_TIMESTAMP
           OR NEW.expired_at IS NULL OR NEW.released_at IS NOT NULL OR NEW.captured_at IS NOT NULL
           OR NEW.capture_ledger_entry_id IS NOT NULL THEN
            RAISE EXCEPTION 'Only a due active reservation may expire' USING ERRCODE = '23514';
        END IF;
    ELSIF NEW.status = 'CAPTURED' THEN
        IF account_row.status <> 'ACTIVE' OR OLD.expires_at IS NOT NULL AND OLD.expires_at <= CURRENT_TIMESTAMP
           OR NEW.captured_at IS NULL OR NEW.released_at IS NOT NULL OR NEW.expired_at IS NOT NULL
           OR NEW.capture_ledger_entry_id IS NULL THEN
            RAISE EXCEPTION 'Invalid reservation capture transition' USING ERRCODE = '23514';
        END IF;
        SELECT * INTO entry_row FROM ledger_journal_entries
        WHERE entry_id = NEW.capture_ledger_entry_id;
        SELECT COUNT(*), MIN(l.side), MIN(l.amount)
          INTO line_count, line_side, line_amount
        FROM ledger_journal_lines l
        WHERE l.entry_id = NEW.capture_ledger_entry_id
          AND l.account_id = account_row.ledger_control_account_id;
        IF entry_row.entry_id IS NULL OR entry_row.status <> 'POSTED'
           OR entry_row.source_code <> 'CUSTOMER_ACCOUNT' OR entry_row.source_id <> NEW.account_id
           OR entry_row.reversal_of_entry_id IS NOT NULL OR entry_row.currency_code <> NEW.currency_code
           OR line_count <> 1 OR line_side <> 'DEBIT' OR line_amount <> NEW.amount THEN
            RAISE EXCEPTION 'Capture must link to one matching posted GL debit for the account'
                USING ERRCODE = '23514';
        END IF;
    ELSE
        RAISE EXCEPTION 'Reservation transition is not allowed' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_account_balance_reservation_guard_trigger
    BEFORE INSERT OR UPDATE ON customer_account_balance_reservations
    FOR EACH ROW EXECUTE FUNCTION customer_account_balance_reservation_guard();

CREATE FUNCTION customer_account_balance_reservation_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Balance reservations cannot be deleted or truncated' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER customer_account_balance_reservations_no_delete
    BEFORE DELETE ON customer_account_balance_reservations
    FOR EACH ROW EXECUTE FUNCTION customer_account_balance_reservation_immutable();
CREATE TRIGGER customer_account_balance_reservations_no_truncate
    BEFORE TRUNCATE ON customer_account_balance_reservations
    FOR EACH STATEMENT EXECUTE FUNCTION customer_account_balance_reservation_immutable();
