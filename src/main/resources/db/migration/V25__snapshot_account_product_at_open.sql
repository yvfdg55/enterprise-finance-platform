-- Immutable account-level snapshot of the product terms used at opening.
-- Historical accounts may have no snapshot; new product-linked accounts must have one.
CREATE TABLE customer_account_product_snapshots (
    snapshot_id UUID PRIMARY KEY,
    account_id UUID NOT NULL UNIQUE REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    product_code VARCHAR(64) NOT NULL,
    product_type VARCHAR(24) NOT NULL
        CHECK (product_type IN ('CURRENT_ACCOUNT', 'SAVINGS_ACCOUNT', 'TERM_DEPOSIT')),
    name_en VARCHAR(160) NOT NULL,
    name_ar VARCHAR(160) NOT NULL,
    description_en TEXT,
    description_ar TEXT,
    minimum_balance NUMERIC(38, 8)
        CHECK (minimum_balance IS NULL OR (minimum_balance >= 0 AND minimum_balance < 1000000000000000000000000000)),
    maximum_balance NUMERIC(38, 8)
        CHECK (maximum_balance IS NULL OR (maximum_balance >= 0 AND maximum_balance < 1000000000000000000000000000)),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    customer_type VARCHAR(16) NOT NULL CHECK (customer_type IN ('INDIVIDUAL', 'COMPANY')),
    captured_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    captured_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    CHECK (maximum_balance IS NULL OR minimum_balance IS NULL OR maximum_balance >= minimum_balance)
);

CREATE INDEX idx_account_product_snapshots_product ON customer_account_product_snapshots(product_id);
CREATE INDEX idx_account_product_snapshots_captured_at ON customer_account_product_snapshots(captured_at, snapshot_id);

CREATE FUNCTION customer_account_product_snapshot_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.product_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM customer_account_product_snapshots s
        WHERE s.account_id = NEW.account_id
          AND s.product_id = NEW.product_id
    ) THEN
        RAISE EXCEPTION 'A product-linked customer account requires an immutable product snapshot'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE CONSTRAINT TRIGGER customer_account_product_snapshot_guard_trigger
AFTER INSERT OR UPDATE OF product_id ON customer_accounts
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION customer_account_product_snapshot_guard();

CREATE FUNCTION customer_account_product_snapshot_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Customer account product snapshots are immutable'
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER customer_account_product_snapshot_no_update_delete
BEFORE UPDATE OR DELETE ON customer_account_product_snapshots
FOR EACH ROW EXECUTE FUNCTION customer_account_product_snapshot_immutable();
