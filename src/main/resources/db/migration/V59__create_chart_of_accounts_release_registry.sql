-- Chart-of-accounts governance groundwork only. No production chart is enabled by this migration.
CREATE TABLE ledger_chart_of_accounts_releases (
    release_id UUID PRIMARY KEY,
    version_code VARCHAR(64) NOT NULL UNIQUE CHECK (version_code ~ '^[A-Z0-9][A-Z0-9._-]{0,63}$'),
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

CREATE INDEX idx_chart_of_accounts_release_status
    ON ledger_chart_of_accounts_releases(lifecycle_status, version_code);

CREATE FUNCTION ledger_chart_of_accounts_release_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Chart-of-accounts releases are append-only' USING ERRCODE = '55000';
    END IF;

    IF NEW.release_id IS DISTINCT FROM OLD.release_id
        OR NEW.version_code IS DISTINCT FROM OLD.version_code
        OR NEW.source_name IS DISTINCT FROM OLD.source_name
        OR NEW.source_version IS DISTINCT FROM OLD.source_version
        OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Chart-of-accounts release identity and source metadata are immutable'
            USING ERRCODE = '55000';
    END IF;

    IF OLD.lifecycle_status = 'RETIRED' THEN
        RAISE EXCEPTION 'A retired chart-of-accounts release cannot be changed' USING ERRCODE = '55000';
    END IF;

    IF OLD.lifecycle_status = 'PROPOSED' AND NEW.lifecycle_status = 'APPROVED' THEN
        IF NEW.approved_by_user_id IS NULL OR NEW.approved_at IS NULL THEN
            RAISE EXCEPTION 'An approved chart-of-accounts release requires an approver and timestamp'
                USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF OLD.lifecycle_status = 'APPROVED' AND NEW.lifecycle_status = 'RETIRED' THEN
        IF NEW.approved_by_user_id IS NOT NULL OR NEW.approved_at IS NOT NULL THEN
            RAISE EXCEPTION 'Retirement cannot retain approval metadata' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    RAISE EXCEPTION 'Invalid chart-of-accounts release lifecycle transition' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER ledger_chart_of_accounts_release_guard_update_delete
    BEFORE UPDATE OR DELETE ON ledger_chart_of_accounts_releases
    FOR EACH ROW EXECUTE FUNCTION ledger_chart_of_accounts_release_guard();

CREATE TRIGGER ledger_chart_of_accounts_release_no_truncate
    BEFORE TRUNCATE ON ledger_chart_of_accounts_releases
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_truncate();
