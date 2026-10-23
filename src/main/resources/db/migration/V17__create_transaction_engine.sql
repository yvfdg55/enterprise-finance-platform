-- A future operation handler may use this category; no retention period is invented here.
INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition)
VALUES ('TRANSACTION_OPERATION', 'CONFIDENTIAL', TRUE)
ON CONFLICT (category_code) DO NOTHING;

INSERT INTO privacy_retention_policies(
    policy_id, category_code, version, status, retention_mode, retention_days, disposition_action)
SELECT md5('privacy-unconfigured:' || category_code)::uuid, category_code, 0,
       'UNCONFIGURED', 'UNCONFIGURED', NULL, 'MANUAL_REVIEW'
FROM privacy_data_categories
WHERE category_code = 'TRANSACTION_OPERATION'
ON CONFLICT (category_code, version) DO NOTHING;

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:transaction:operations:create')::uuid, 'transaction:operations:create'),
    (md5('permission:transaction:operations:create:any')::uuid, 'transaction:operations:create:any'),
    (md5('permission:transaction:operations:process')::uuid, 'transaction:operations:process'),
    (md5('permission:transaction:operations:retry')::uuid, 'transaction:operations:retry'),
    (md5('permission:transaction:operations:read:own')::uuid, 'transaction:operations:read:own'),
    (md5('permission:transaction:operations:read:any')::uuid, 'transaction:operations:read:any')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE transaction_engine_operations (
    operation_id UUID PRIMARY KEY,
    operation_type VARCHAR(64) NOT NULL CHECK (operation_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('INITIATED', 'PROCESSING', 'COMPLETED', 'FAILED', 'REVERSED')),
    source_type VARCHAR(64) NOT NULL CHECK (source_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    source_id UUID NOT NULL,
    reference_type VARCHAR(64),
    reference_id UUID,
    recovery_of_operation_id UUID REFERENCES transaction_engine_operations(operation_id) ON DELETE RESTRICT,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    amount NUMERIC(38, 8) NOT NULL CHECK (amount > 0 AND amount < 1000000000000000000000000000000),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    requires_available_funds BOOLEAN NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    idempotency_key_hash VARCHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash VARCHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processing_started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    reversed_at TIMESTAMPTZ,
    ledger_entry_id UUID REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    reservation_id UUID REFERENCES customer_account_balance_reservations(reservation_id) ON DELETE RESTRICT,
    reversal_entry_id UUID REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    result_code VARCHAR(64) CHECK (result_code IS NULL OR result_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    failure_code VARCHAR(64) CHECK (failure_code IS NULL OR failure_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    CHECK ((reference_type IS NULL AND reference_id IS NULL)
        OR (reference_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$' AND reference_id IS NOT NULL)),
    CHECK (recovery_of_operation_id IS NULL OR recovery_of_operation_id <> operation_id),
    CHECK ((status IN ('COMPLETED', 'REVERSED') AND completed_at IS NOT NULL AND result_code IS NOT NULL)
        OR (status NOT IN ('COMPLETED', 'REVERSED') AND completed_at IS NULL AND result_code IS NULL)),
    CHECK ((status = 'FAILED' AND failed_at IS NOT NULL AND failure_code IS NOT NULL)
        OR (status <> 'FAILED' AND failed_at IS NULL AND failure_code IS NULL)),
    CHECK ((status = 'REVERSED' AND reversed_at IS NOT NULL AND reversal_entry_id IS NOT NULL)
        OR (status <> 'REVERSED' AND reversed_at IS NULL AND reversal_entry_id IS NULL)),
    CHECK ((status = 'INITIATED' AND attempt_count = 0 AND processing_started_at IS NULL)
        OR (status <> 'INITIATED' AND attempt_count > 0 AND processing_started_at IS NOT NULL)),
    CHECK ((status IN ('INITIATED', 'PROCESSING', 'FAILED') AND ledger_entry_id IS NULL AND reservation_id IS NULL)
        OR (status IN ('COMPLETED', 'REVERSED') AND ledger_entry_id IS NOT NULL)),
    CHECK (NOT requires_available_funds OR status NOT IN ('COMPLETED', 'REVERSED') OR reservation_id IS NOT NULL)
);

CREATE UNIQUE INDEX uq_transaction_engine_single_recovery
    ON transaction_engine_operations(recovery_of_operation_id)
    WHERE recovery_of_operation_id IS NOT NULL;
CREATE INDEX idx_transaction_engine_status_time
    ON transaction_engine_operations(status, created_at DESC);
CREATE INDEX idx_transaction_engine_account_time
    ON transaction_engine_operations(customer_account_id, created_at DESC);
CREATE INDEX idx_transaction_engine_ledger_entry
    ON transaction_engine_operations(ledger_entry_id) WHERE ledger_entry_id IS NOT NULL;

CREATE FUNCTION transaction_engine_operation_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    account_currency VARCHAR(3);
    control_account_id UUID;
    ledger_status VARCHAR(16);
    ledger_source VARCHAR(64);
    ledger_source_id UUID;
    ledger_currency VARCHAR(3);
    ledger_reversal_of UUID;
    matching_lines INTEGER;
    matching_amount NUMERIC;
    reservation_account_id UUID;
    reservation_amount NUMERIC;
    reservation_currency VARCHAR(3);
    reservation_source VARCHAR(64);
    reservation_source_id UUID;
    reservation_status VARCHAR(16);
    reservation_capture_entry UUID;
    reversal_status VARCHAR(16);
    reversal_of UUID;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'INITIATED' OR NEW.attempt_count <> 0 OR NEW.processing_started_at IS NOT NULL
           OR NEW.completed_at IS NOT NULL OR NEW.failed_at IS NOT NULL OR NEW.reversed_at IS NOT NULL
           OR NEW.ledger_entry_id IS NOT NULL OR NEW.reservation_id IS NOT NULL OR NEW.reversal_entry_id IS NOT NULL
           OR NEW.result_code IS NOT NULL OR NEW.failure_code IS NOT NULL THEN
            RAISE EXCEPTION 'Financial operations must be initiated without execution results' USING ERRCODE = '23514';
        END IF;
        SELECT base_currency INTO account_currency FROM customer_accounts
        WHERE account_id = NEW.customer_account_id;
        IF NOT FOUND OR account_currency <> NEW.currency_code THEN
            RAISE EXCEPTION 'Financial operation account currency mismatch' USING ERRCODE = '23514';
        END IF;
        IF NEW.recovery_of_operation_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM transaction_engine_operations parent
            WHERE parent.operation_id = NEW.recovery_of_operation_id
              AND parent.status = 'FAILED'
              AND parent.operation_type = NEW.operation_type
              AND parent.source_type = NEW.source_type
              AND parent.source_id = NEW.source_id
              AND parent.customer_account_id = NEW.customer_account_id
              AND parent.amount = NEW.amount
              AND parent.currency_code = NEW.currency_code
              AND parent.request_fingerprint = NEW.request_fingerprint
        ) THEN
            RAISE EXCEPTION 'Recovery must reference an equivalent failed operation' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.operation_id IS DISTINCT FROM OLD.operation_id
       OR NEW.operation_type IS DISTINCT FROM OLD.operation_type
       OR NEW.source_type IS DISTINCT FROM OLD.source_type OR NEW.source_id IS DISTINCT FROM OLD.source_id
       OR NEW.reference_type IS DISTINCT FROM OLD.reference_type OR NEW.reference_id IS DISTINCT FROM OLD.reference_id
       OR NEW.recovery_of_operation_id IS DISTINCT FROM OLD.recovery_of_operation_id
       OR NEW.customer_account_id IS DISTINCT FROM OLD.customer_account_id
       OR NEW.amount IS DISTINCT FROM OLD.amount OR NEW.currency_code IS DISTINCT FROM OLD.currency_code
       OR NEW.requires_available_funds IS DISTINCT FROM OLD.requires_available_funds
       OR NEW.request_fingerprint IS DISTINCT FROM OLD.request_fingerprint
       OR NEW.idempotency_key_hash IS DISTINCT FROM OLD.idempotency_key_hash
       OR NEW.request_hash IS DISTINCT FROM OLD.request_hash
       OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Financial operation request data is immutable' USING ERRCODE = '55000';
    END IF;

    IF OLD.status = 'INITIATED' AND NEW.status = 'PROCESSING' THEN
        IF NEW.attempt_count <> OLD.attempt_count + 1 OR NEW.processing_started_at IS NULL
           OR NEW.completed_at IS NOT NULL OR NEW.failed_at IS NOT NULL OR NEW.reversed_at IS NOT NULL
           OR NEW.ledger_entry_id IS NOT NULL OR NEW.reservation_id IS NOT NULL
           OR NEW.result_code IS NOT NULL OR NEW.failure_code IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid initiation to processing transition' USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status = 'PROCESSING' AND NEW.status = 'COMPLETED' THEN
        IF NEW.attempt_count <> OLD.attempt_count OR NEW.processing_started_at IS NULL
           OR NEW.completed_at IS NULL OR NEW.failed_at IS NOT NULL OR NEW.reversed_at IS NOT NULL
           OR NEW.ledger_entry_id IS NULL OR NEW.result_code IS NULL OR NEW.failure_code IS NOT NULL
           OR (NEW.requires_available_funds AND NEW.reservation_id IS NULL) THEN
            RAISE EXCEPTION 'Invalid processing to completion transition' USING ERRCODE = '23514';
        END IF;
        SELECT status, source_code, source_id, currency_code, reversal_of_entry_id
          INTO ledger_status, ledger_source, ledger_source_id, ledger_currency, ledger_reversal_of
        FROM ledger_journal_entries WHERE entry_id = NEW.ledger_entry_id;
        SELECT a.base_currency, a.ledger_control_account_id INTO account_currency, control_account_id
        FROM customer_accounts a WHERE a.account_id = NEW.customer_account_id;
        SELECT COUNT(*), MIN(amount) INTO matching_lines, matching_amount
        FROM ledger_journal_lines WHERE entry_id = NEW.ledger_entry_id
          AND account_id = control_account_id AND currency_code = NEW.currency_code;
        IF ledger_status <> 'POSTED' OR ledger_source <> 'CUSTOMER_ACCOUNT'
           OR ledger_source_id <> NEW.customer_account_id OR ledger_currency <> NEW.currency_code
           OR ledger_reversal_of IS NOT NULL OR matching_lines <> 1 OR matching_amount <> NEW.amount THEN
            RAISE EXCEPTION 'Completion must link one exact posted account GL movement' USING ERRCODE = '23514';
        END IF;
        IF NEW.requires_available_funds AND NOT EXISTS (
            SELECT 1 FROM customer_account_balance_reservations r
            WHERE r.reservation_id = NEW.reservation_id
              AND r.account_id = NEW.customer_account_id AND r.amount = NEW.amount
              AND r.currency_code = NEW.currency_code AND r.source_type = 'TRANSACTION_ENGINE'
              AND r.source_id = NEW.operation_id AND r.status = 'CAPTURED'
              AND r.capture_ledger_entry_id = NEW.ledger_entry_id
        ) THEN
            RAISE EXCEPTION 'Funded operation must capture its matching reservation in the same transaction'
                USING ERRCODE = '23514';
        ELSIF NOT NEW.requires_available_funds AND NEW.reservation_id IS NOT NULL THEN
            RAISE EXCEPTION 'Unexpected reservation for an operation not consuming available funds'
                USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status = 'PROCESSING' AND NEW.status = 'FAILED' THEN
        IF NEW.attempt_count <> OLD.attempt_count OR NEW.failed_at IS NULL OR NEW.failure_code IS NULL
           OR NEW.ledger_entry_id IS NOT NULL OR NEW.reservation_id IS NOT NULL
           OR NEW.completed_at IS NOT NULL OR NEW.reversed_at IS NOT NULL OR NEW.result_code IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid processing to failure transition' USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status = 'COMPLETED' AND NEW.status = 'REVERSED' THEN
        IF NEW.attempt_count <> OLD.attempt_count OR NEW.completed_at IS DISTINCT FROM OLD.completed_at
           OR NEW.reversed_at IS NULL OR NEW.reversal_entry_id IS NULL
           OR NEW.ledger_entry_id IS DISTINCT FROM OLD.ledger_entry_id
           OR NEW.reservation_id IS DISTINCT FROM OLD.reservation_id
           OR NEW.result_code IS DISTINCT FROM OLD.result_code OR NEW.failure_code IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid completed to reversed transition' USING ERRCODE = '23514';
        END IF;
        SELECT status INTO ledger_status FROM ledger_journal_entries WHERE entry_id = OLD.ledger_entry_id;
        SELECT status, reversal_of_entry_id INTO reversal_status, reversal_of
        FROM ledger_journal_entries WHERE entry_id = NEW.reversal_entry_id;
        IF ledger_status <> 'REVERSED' OR reversal_status <> 'POSTED' OR reversal_of <> OLD.ledger_entry_id THEN
            RAISE EXCEPTION 'Reversal must reference the posted reversal of the operation journal' USING ERRCODE = '23514';
        END IF;
        IF OLD.reservation_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM customer_account_balance_reservations r
            WHERE r.reservation_id = OLD.reservation_id
              AND (r.status IN ('RELEASED', 'EXPIRED')
                   OR (r.status = 'CAPTURED' AND r.capture_ledger_entry_id = OLD.ledger_entry_id))
        ) THEN
            RAISE EXCEPTION 'Reversal is inconsistent with the linked balance reservation' USING ERRCODE = '23514';
        END IF;
    ELSE
        RAISE EXCEPTION 'Financial operation transition is not allowed' USING ERRCODE = '55000';
    END IF;

    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER transaction_engine_operation_guard_trigger
    BEFORE INSERT OR UPDATE ON transaction_engine_operations
    FOR EACH ROW EXECUTE FUNCTION transaction_engine_operation_guard();

CREATE FUNCTION transaction_engine_operation_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Financial operation records cannot be deleted or truncated' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER transaction_engine_operations_no_delete
    BEFORE DELETE ON transaction_engine_operations
    FOR EACH ROW EXECUTE FUNCTION transaction_engine_operation_immutable();
CREATE TRIGGER transaction_engine_operations_no_truncate
    BEFORE TRUNCATE ON transaction_engine_operations
    FOR EACH STATEMENT EXECUTE FUNCTION transaction_engine_operation_immutable();
