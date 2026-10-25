CREATE TABLE account_product_channel_branch_limits (
    limit_id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    channel_code VARCHAR(20) NOT NULL
        CHECK (channel_code IN ('BRANCH', 'ATM', 'MOBILE', 'INTERNET', 'POS', 'CALL_CENTER', 'INTERNAL')),
    branch_id UUID REFERENCES bank_branches(branch_id) ON DELETE RESTRICT,
    operation_type VARCHAR(8) NOT NULL
        CHECK (operation_type IN ('CREDIT', 'DEBIT', 'ANY')),
    daily_credit_limit NUMERIC(38, 8)
        CHECK (daily_credit_limit IS NULL OR (daily_credit_limit >= 0 AND daily_credit_limit < 1000000000000000000000000000)),
    daily_debit_limit NUMERIC(38, 8)
        CHECK (daily_debit_limit IS NULL OR (daily_debit_limit >= 0 AND daily_debit_limit < 1000000000000000000000000000)),
    daily_transaction_count_limit INTEGER
        CHECK (daily_transaction_count_limit IS NULL OR daily_transaction_count_limit >= 0),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (daily_credit_limit IS NOT NULL OR daily_debit_limit IS NOT NULL
        OR daily_transaction_count_limit IS NOT NULL),
    UNIQUE (product_id, channel_code, branch_id, operation_type)
);

CREATE INDEX idx_product_channel_branch_limits_lookup
    ON account_product_channel_branch_limits(product_id, channel_code, branch_id, operation_type);

CREATE UNIQUE INDEX uq_product_channel_limits_without_branch
    ON account_product_channel_branch_limits(product_id, channel_code, operation_type)
    WHERE branch_id IS NULL;

CREATE FUNCTION account_product_channel_branch_limit_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    product_status VARCHAR(16);
BEGIN
    IF TG_OP = 'DELETE' THEN
        SELECT status INTO product_status FROM account_products WHERE product_id = OLD.product_id;
    ELSE
        SELECT status INTO product_status FROM account_products WHERE product_id = NEW.product_id;
    END IF;
    IF product_status IS NULL THEN
        RAISE EXCEPTION 'The account product for the channel limit does not exist' USING ERRCODE = '23503';
    END IF;
    IF product_status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Channel and branch limits cannot be changed after product activation'
            USING ERRCODE = '55000';
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.branch_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM bank_branches b WHERE b.branch_id = NEW.branch_id AND b.status = 'ACTIVE'
    ) THEN
        RAISE EXCEPTION 'A channel and branch limit requires an active branch' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER account_product_channel_branch_limit_guard_trigger
    BEFORE INSERT OR UPDATE OR DELETE ON account_product_channel_branch_limits
    FOR EACH ROW EXECUTE FUNCTION account_product_channel_branch_limit_guard();

CREATE TABLE customer_account_product_channel_branch_limit_snapshots (
    snapshot_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    limit_id UUID NOT NULL REFERENCES account_product_channel_branch_limits(limit_id) ON DELETE RESTRICT,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    channel_code VARCHAR(20) NOT NULL,
    branch_id UUID REFERENCES bank_branches(branch_id) ON DELETE RESTRICT,
    operation_type VARCHAR(8) NOT NULL CHECK (operation_type IN ('CREDIT', 'DEBIT', 'ANY')),
    daily_credit_limit NUMERIC(38, 8),
    daily_debit_limit NUMERIC(38, 8),
    daily_transaction_count_limit INTEGER,
    captured_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    captured_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    UNIQUE (account_id, limit_id),
    CHECK (daily_credit_limit IS NOT NULL OR daily_debit_limit IS NOT NULL
        OR daily_transaction_count_limit IS NOT NULL)
);

CREATE INDEX idx_account_limit_snapshots_lookup
    ON customer_account_product_channel_branch_limit_snapshots(account_id, channel_code, branch_id, operation_type);

CREATE FUNCTION customer_account_product_channel_branch_limit_snapshot_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account channel and branch limit snapshots are immutable'
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_account_product_channel_branch_limit_snapshot_no_update_delete
BEFORE UPDATE OR DELETE ON customer_account_product_channel_branch_limit_snapshots
FOR EACH ROW EXECUTE FUNCTION customer_account_product_channel_branch_limit_snapshot_immutable();
