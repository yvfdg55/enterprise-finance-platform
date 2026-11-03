-- Reference catalog groundwork only. No currency is enabled by this migration.
-- Production rows must come from an approved ISO 4217 or jurisdictional source.
CREATE TABLE ledger_currency_reference_catalog (
    currency_code VARCHAR(3) PRIMARY KEY CHECK (currency_code ~ '^[A-Z]{3}$'),
    numeric_code SMALLINT CHECK (numeric_code IS NULL OR numeric_code BETWEEN 1 AND 999),
    currency_name_en VARCHAR(160) NOT NULL CHECK (length(btrim(currency_name_en)) > 0),
    currency_name_ar VARCHAR(160) NOT NULL CHECK (length(btrim(currency_name_ar)) > 0),
    fraction_digits SMALLINT NOT NULL CHECK (fraction_digits BETWEEN 0 AND 8),
    source_name VARCHAR(160) NOT NULL CHECK (length(btrim(source_name)) > 0),
    source_version VARCHAR(80) NOT NULL CHECK (length(btrim(source_version)) > 0),
    lifecycle_status VARCHAR(16) NOT NULL CHECK (lifecycle_status IN ('PROPOSED', 'APPROVED', 'RETIRED')),
    approved_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    approved_at TIMESTAMPTZ,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((lifecycle_status = 'APPROVED' AND approved_by_user_id IS NOT NULL AND approved_at IS NOT NULL)
        OR (lifecycle_status IN ('PROPOSED', 'RETIRED') AND approved_by_user_id IS NULL AND approved_at IS NULL))
);

CREATE INDEX idx_currency_reference_status ON ledger_currency_reference_catalog(lifecycle_status, currency_code);

CREATE FUNCTION ledger_currency_reference_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Currency reference records are append-only' USING ERRCODE = '55000';
    END IF;

    IF NEW.currency_code IS DISTINCT FROM OLD.currency_code
        OR NEW.numeric_code IS DISTINCT FROM OLD.numeric_code
        OR NEW.currency_name_en IS DISTINCT FROM OLD.currency_name_en
        OR NEW.currency_name_ar IS DISTINCT FROM OLD.currency_name_ar
        OR NEW.fraction_digits IS DISTINCT FROM OLD.fraction_digits
        OR NEW.source_name IS DISTINCT FROM OLD.source_name
        OR NEW.source_version IS DISTINCT FROM OLD.source_version
        OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Currency reference identity and source metadata are immutable' USING ERRCODE = '55000';
    END IF;

    IF OLD.lifecycle_status = 'RETIRED' THEN
        RAISE EXCEPTION 'A retired currency reference cannot be changed' USING ERRCODE = '55000';
    END IF;

    IF OLD.lifecycle_status = 'PROPOSED' AND NEW.lifecycle_status = 'APPROVED' THEN
        IF NEW.approved_by_user_id IS NULL OR NEW.approved_at IS NULL THEN
            RAISE EXCEPTION 'An approved currency reference requires an approver and timestamp' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF OLD.lifecycle_status = 'APPROVED' AND NEW.lifecycle_status = 'RETIRED' THEN
        IF NEW.approved_by_user_id IS NOT NULL OR NEW.approved_at IS NOT NULL THEN
            RAISE EXCEPTION 'Retirement cannot replace the original approval metadata' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    RAISE EXCEPTION 'Invalid currency reference lifecycle transition' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER ledger_currency_reference_guard_update_delete
    BEFORE UPDATE OR DELETE ON ledger_currency_reference_catalog
    FOR EACH ROW EXECUTE FUNCTION ledger_currency_reference_guard();

CREATE TRIGGER ledger_currency_reference_no_truncate
    BEFORE TRUNCATE ON ledger_currency_reference_catalog
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_truncate();
