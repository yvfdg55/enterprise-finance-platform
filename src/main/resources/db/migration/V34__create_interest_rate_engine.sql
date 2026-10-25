INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:products:interest:update')::uuid, 'accounts:products:interest:update'),
    (md5('permission:accounts:interest:accrue')::uuid, 'accounts:interest:accrue')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE account_product_interest_rate_versions (
    rate_version_id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    rate_type VARCHAR(16) NOT NULL CHECK (rate_type IN ('FIXED', 'TIERED')),
    annual_rate NUMERIC(20, 12),
    day_count_basis VARCHAR(16) NOT NULL CHECK (day_count_basis IN ('ACTUAL_365', 'ACTUAL_366', 'THIRTY_360')),
    accrual_frequency VARCHAR(16) NOT NULL CHECK (accrual_frequency IN ('DAILY', 'MONTHLY')),
    effective_from DATE NOT NULL,
    effective_to DATE,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (product_id, currency_code, version_no),
    CHECK (effective_to IS NULL OR effective_to > effective_from),
    CHECK ((rate_type = 'FIXED' AND annual_rate IS NOT NULL AND annual_rate >= 0)
        OR (rate_type = 'TIERED' AND annual_rate IS NULL))
);

CREATE TABLE account_product_interest_rate_tiers (
    tier_id UUID PRIMARY KEY,
    rate_version_id UUID NOT NULL REFERENCES account_product_interest_rate_versions(rate_version_id) ON DELETE RESTRICT,
    tier_order INTEGER NOT NULL CHECK (tier_order > 0),
    lower_balance NUMERIC(38, 8) NOT NULL CHECK (lower_balance >= 0),
    upper_balance NUMERIC(38, 8),
    annual_rate NUMERIC(20, 12) NOT NULL CHECK (annual_rate >= 0),
    UNIQUE (rate_version_id, tier_order),
    CHECK (upper_balance IS NULL OR upper_balance > lower_balance)
);

CREATE TABLE customer_account_interest_rate_snapshots (
    snapshot_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    rate_version_id UUID NOT NULL REFERENCES account_product_interest_rate_versions(rate_version_id) ON DELETE RESTRICT,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    captured_at TIMESTAMPTZ NOT NULL,
    captured_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    UNIQUE (account_id, currency_code)
);

CREATE TABLE account_interest_accruals (
    accrual_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    snapshot_id UUID NOT NULL REFERENCES customer_account_interest_rate_snapshots(snapshot_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    base_amount NUMERIC(38, 8) NOT NULL CHECK (base_amount >= 0),
    annual_rate NUMERIC(20, 12) NOT NULL CHECK (annual_rate >= 0),
    day_count_basis VARCHAR(16) NOT NULL CHECK (day_count_basis IN ('ACTUAL_365', 'ACTUAL_366', 'THIRTY_360')),
    day_count NUMERIC(20, 8) NOT NULL CHECK (day_count > 0),
    interest_amount NUMERIC(38, 8) NOT NULL CHECK (interest_amount >= 0),
    status VARCHAR(16) NOT NULL CHECK (status = 'CALCULATED'),
    calculated_at TIMESTAMPTZ NOT NULL,
    calculated_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    UNIQUE (account_id, currency_code, period_start, period_end)
);

CREATE INDEX idx_interest_rates_lookup
    ON account_product_interest_rate_versions(product_id, currency_code, effective_from, effective_to);
CREATE INDEX idx_interest_accruals_account_period
    ON account_interest_accruals(account_id, currency_code, period_start, period_end);

CREATE FUNCTION interest_rate_version_insert_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM account_products WHERE product_id = NEW.product_id AND status = 'DRAFT')
       OR NOT EXISTS (SELECT 1 FROM account_product_currencies
                      WHERE product_id = NEW.product_id AND currency_code = NEW.currency_code) THEN
        RAISE EXCEPTION 'Interest rates may only be configured for draft products and supported currencies'
            USING ERRCODE = '23514';
    END IF;
    IF EXISTS (
        SELECT 1 FROM account_product_interest_rate_versions r
        WHERE r.product_id = NEW.product_id AND r.currency_code = NEW.currency_code
          AND daterange(r.effective_from, r.effective_to, '[)')
              && daterange(NEW.effective_from, NEW.effective_to, '[)')
    ) THEN
        RAISE EXCEPTION 'Interest rate effective periods must not overlap' USING ERRCODE = '23P01';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER interest_rate_version_insert_guard_trigger
    BEFORE INSERT ON account_product_interest_rate_versions
    FOR EACH ROW EXECUTE FUNCTION interest_rate_version_insert_guard();

CREATE FUNCTION interest_configuration_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Interest rate configuration is immutable' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER interest_rate_versions_no_update_delete
    BEFORE UPDATE OR DELETE ON account_product_interest_rate_versions
    FOR EACH ROW EXECUTE FUNCTION interest_configuration_immutable();
CREATE TRIGGER interest_rate_tiers_no_update_delete
    BEFORE UPDATE OR DELETE ON account_product_interest_rate_tiers
    FOR EACH ROW EXECUTE FUNCTION interest_configuration_immutable();
CREATE TRIGGER interest_snapshots_no_update_delete
    BEFORE UPDATE OR DELETE ON customer_account_interest_rate_snapshots
    FOR EACH ROW EXECUTE FUNCTION interest_configuration_immutable();
CREATE TRIGGER interest_accruals_no_update_delete
    BEFORE UPDATE OR DELETE ON account_interest_accruals
    FOR EACH ROW EXECUTE FUNCTION interest_configuration_immutable();
