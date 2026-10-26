INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:transaction:transfers:create')::uuid, 'transaction:transfers:create'),
    (md5('permission:transaction:transfers:create:any')::uuid, 'transaction:transfers:create:any'),
    (md5('permission:transaction:transfers:read:own')::uuid, 'transaction:transfers:read:own'),
    (md5('permission:transaction:transfers:read:any')::uuid, 'transaction:transfers:read:any')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE internal_transfers (
    transfer_id UUID PRIMARY KEY,
    source_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    destination_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    amount NUMERIC(38, 8) NOT NULL CHECK (amount > 0 AND amount < 1000000000000000000000000000000),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    status VARCHAR(16) NOT NULL CHECK (status IN ('INITIATED', 'PROCESSING', 'COMPLETED', 'FAILED')),
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processing_started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    failure_code VARCHAR(64) CHECK (failure_code IS NULL OR failure_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    source_reservation_id UUID REFERENCES customer_account_balance_reservations(reservation_id) ON DELETE RESTRICT,
    debit_ledger_entry_id UUID REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    credit_ledger_entry_id UUID REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    CHECK (source_account_id <> destination_account_id),
    CHECK ((status = 'INITIATED' AND processing_started_at IS NULL AND completed_at IS NULL AND failed_at IS NULL AND failure_code IS NULL)
        OR (status = 'PROCESSING' AND processing_started_at IS NOT NULL AND completed_at IS NULL AND failed_at IS NULL AND failure_code IS NULL)
        OR (status = 'COMPLETED' AND processing_started_at IS NOT NULL AND completed_at IS NOT NULL AND failed_at IS NULL AND failure_code IS NULL
            AND source_reservation_id IS NOT NULL AND debit_ledger_entry_id IS NOT NULL AND credit_ledger_entry_id IS NOT NULL)
        OR (status = 'FAILED' AND processing_started_at IS NOT NULL AND completed_at IS NULL AND failed_at IS NOT NULL AND failure_code IS NOT NULL
            AND source_reservation_id IS NULL AND debit_ledger_entry_id IS NULL AND credit_ledger_entry_id IS NULL))
);

CREATE INDEX idx_internal_transfers_source_created ON internal_transfers(source_account_id, created_at DESC);
CREATE INDEX idx_internal_transfers_destination_created ON internal_transfers(destination_account_id, created_at DESC);
CREATE INDEX idx_internal_transfers_status_created ON internal_transfers(status, created_at DESC);

CREATE FUNCTION internal_transfer_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'INITIATED' OR NEW.source_account_id = NEW.destination_account_id
           OR NEW.processing_started_at IS NOT NULL OR NEW.completed_at IS NOT NULL OR NEW.failed_at IS NOT NULL
           OR NEW.failure_code IS NOT NULL OR NEW.source_reservation_id IS NOT NULL
           OR NEW.debit_ledger_entry_id IS NOT NULL OR NEW.credit_ledger_entry_id IS NOT NULL THEN
            RAISE EXCEPTION 'Internal transfer must start in INITIATED state' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF NEW.transfer_id IS DISTINCT FROM OLD.transfer_id
       OR NEW.source_account_id IS DISTINCT FROM OLD.source_account_id
       OR NEW.destination_account_id IS DISTINCT FROM OLD.destination_account_id
       OR NEW.amount IS DISTINCT FROM OLD.amount
       OR NEW.currency_code IS DISTINCT FROM OLD.currency_code
       OR NEW.idempotency_key_hash IS DISTINCT FROM OLD.idempotency_key_hash
       OR NEW.request_hash IS DISTINCT FROM OLD.request_hash
       OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Internal transfer request data is immutable' USING ERRCODE = '55000';
    END IF;
    IF OLD.status = 'INITIATED' AND NEW.status = 'PROCESSING' THEN
        IF NEW.processing_started_at IS NULL OR NEW.completed_at IS NOT NULL OR NEW.failed_at IS NOT NULL
           OR NEW.failure_code IS NOT NULL OR NEW.source_reservation_id IS NOT NULL
           OR NEW.debit_ledger_entry_id IS NOT NULL OR NEW.credit_ledger_entry_id IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid transfer processing transition' USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status = 'PROCESSING' AND NEW.status = 'COMPLETED' THEN
        IF NEW.processing_started_at IS NULL OR NEW.completed_at IS NULL OR NEW.failed_at IS NOT NULL
           OR NEW.failure_code IS NOT NULL OR NEW.source_reservation_id IS NULL
           OR NEW.debit_ledger_entry_id IS NULL OR NEW.credit_ledger_entry_id IS NULL THEN
            RAISE EXCEPTION 'Invalid transfer completion transition' USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status = 'PROCESSING' AND NEW.status = 'FAILED' THEN
        IF NEW.processing_started_at IS NULL OR NEW.completed_at IS NOT NULL OR NEW.failed_at IS NULL
           OR NEW.failure_code IS NULL OR NEW.source_reservation_id IS NOT NULL
           OR NEW.debit_ledger_entry_id IS NOT NULL OR NEW.credit_ledger_entry_id IS NOT NULL THEN
            RAISE EXCEPTION 'Invalid transfer failure transition' USING ERRCODE = '23514';
        END IF;
    ELSE
        RAISE EXCEPTION 'Internal transfer transition is not allowed' USING ERRCODE = '55000';
    END IF;
    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER internal_transfer_guard_trigger
    BEFORE INSERT OR UPDATE ON internal_transfers
    FOR EACH ROW EXECUTE FUNCTION internal_transfer_guard();

CREATE FUNCTION internal_transfer_reject_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Internal transfer records cannot be deleted or truncated' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER internal_transfers_no_delete BEFORE DELETE ON internal_transfers
    FOR EACH ROW EXECUTE FUNCTION internal_transfer_reject_mutation();
CREATE TRIGGER internal_transfers_no_truncate BEFORE TRUNCATE ON internal_transfers
    FOR EACH STATEMENT EXECUTE FUNCTION internal_transfer_reject_mutation();
