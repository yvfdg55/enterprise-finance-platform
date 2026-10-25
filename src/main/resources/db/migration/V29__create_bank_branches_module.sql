CREATE TABLE bank_branches (
    branch_id UUID PRIMARY KEY,
    branch_code VARCHAR(32) NOT NULL UNIQUE CHECK (branch_code ~ '^[A-Z][A-Z0-9_-]{2,31}$'),
    name_en VARCHAR(160) NOT NULL CHECK (length(btrim(name_en)) > 0),
    name_ar VARCHAR(160) NOT NULL CHECK (length(btrim(name_ar)) > 0),
    region_en VARCHAR(160),
    region_ar VARCHAR(160),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'ACTIVE', 'SUSPENDED', 'CLOSED')),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (region_en IS NULL OR length(btrim(region_en)) > 0),
    CHECK (region_ar IS NULL OR length(btrim(region_ar)) > 0)
);

CREATE INDEX idx_bank_branches_status_code ON bank_branches(status, branch_code);

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:branches:create')::uuid, 'branches:create'),
    (md5('permission:branches:read')::uuid, 'branches:read'),
    (md5('permission:branches:update')::uuid, 'branches:update'),
    (md5('permission:branches:activate')::uuid, 'branches:activate'),
    (md5('permission:branches:suspend')::uuid, 'branches:suspend'),
    (md5('permission:branches:close')::uuid, 'branches:close')
ON CONFLICT (code) DO NOTHING;

CREATE FUNCTION bank_branch_status_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.branch_id IS DISTINCT FROM OLD.branch_id
       OR NEW.branch_code IS DISTINCT FROM OLD.branch_code
       OR NEW.name_en IS DISTINCT FROM OLD.name_en
       OR NEW.name_ar IS DISTINCT FROM OLD.name_ar
       OR NEW.region_en IS DISTINCT FROM OLD.region_en
       OR NEW.region_ar IS DISTINCT FROM OLD.region_ar
       OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at
       OR NEW.status IS NOT DISTINCT FROM OLD.status THEN
        RAISE EXCEPTION 'Bank branch identity fields are immutable except for approved lifecycle transitions'
            USING ERRCODE = '55000';
    END IF;

    IF NOT ((OLD.status = 'DRAFT' AND NEW.status = 'ACTIVE')
        OR (OLD.status = 'ACTIVE' AND NEW.status IN ('SUSPENDED', 'CLOSED'))
        OR (OLD.status = 'SUSPENDED' AND NEW.status IN ('ACTIVE', 'CLOSED'))) THEN
        RAISE EXCEPTION 'Bank branch status transition is not permitted'
            USING ERRCODE = '23514';
    END IF;

    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER bank_branch_status_transition_guard
    BEFORE UPDATE ON bank_branches
    FOR EACH ROW EXECUTE FUNCTION bank_branch_status_guard();

CREATE FUNCTION bank_branch_delete_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Bank branch records are retained and cannot be deleted'
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER bank_branches_no_delete
    BEFORE DELETE ON bank_branches
    FOR EACH ROW EXECUTE FUNCTION bank_branch_delete_guard();

CREATE TRIGGER bank_branches_no_truncate
    BEFORE TRUNCATE ON bank_branches
    FOR EACH STATEMENT EXECUTE FUNCTION bank_branch_delete_guard();
