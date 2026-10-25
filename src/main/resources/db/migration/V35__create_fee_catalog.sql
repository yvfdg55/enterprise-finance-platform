INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:products:fees:update')::uuid, 'accounts:products:fees:update'),
    (md5('permission:accounts:fees:exemption')::uuid, 'accounts:fees:exemption'),
    (md5('permission:transaction:operations:fee:quote')::uuid, 'transaction:operations:fee:quote')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE account_product_fee_versions (
    fee_version_id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    channel_code VARCHAR(20) CHECK (channel_code IS NULL OR channel_code IN ('BRANCH','ATM','MOBILE','INTERNET','POS','CALL_CENTER','INTERNAL')),
    fee_type VARCHAR(16) NOT NULL CHECK (fee_type IN ('FIXED','PERCENTAGE')),
    fixed_amount NUMERIC(38, 8),
    percentage_rate NUMERIC(20, 12),
    minimum_amount NUMERIC(38, 8),
    maximum_amount NUMERIC(38, 8),
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    effective_from DATE NOT NULL,
    effective_to DATE,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(product_id, currency_code, channel_code, version_no),
    CHECK (effective_to IS NULL OR effective_to > effective_from),
    CHECK ((fee_type = 'FIXED' AND fixed_amount IS NOT NULL AND fixed_amount >= 0 AND percentage_rate IS NULL)
        OR (fee_type = 'PERCENTAGE' AND percentage_rate IS NOT NULL AND percentage_rate >= 0 AND fixed_amount IS NULL)),
    CHECK (minimum_amount IS NULL OR minimum_amount >= 0),
    CHECK (maximum_amount IS NULL OR (maximum_amount >= 0 AND (minimum_amount IS NULL OR maximum_amount >= minimum_amount)))
);

CREATE TABLE customer_account_fee_snapshots (
    snapshot_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    fee_version_id UUID NOT NULL REFERENCES account_product_fee_versions(fee_version_id) ON DELETE RESTRICT,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    channel_code VARCHAR(20),
    fee_type VARCHAR(16) NOT NULL,
    fixed_amount NUMERIC(38, 8),
    percentage_rate NUMERIC(20, 12),
    minimum_amount NUMERIC(38, 8),
    maximum_amount NUMERIC(38, 8),
    captured_at TIMESTAMPTZ NOT NULL,
    captured_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    UNIQUE(account_id, fee_version_id)
);

CREATE TABLE customer_account_fee_exemptions (
    exemption_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    channel_code VARCHAR(20),
    effective_from DATE NOT NULL,
    effective_to DATE,
    reason_code VARCHAR(64) NOT NULL,
    approved_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (effective_to IS NULL OR effective_to > effective_from)
);

CREATE TABLE transaction_operation_fee_quotes (
    quote_id UUID PRIMARY KEY,
    operation_id UUID NOT NULL UNIQUE REFERENCES transaction_engine_operations(operation_id) ON DELETE RESTRICT,
    account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    fee_version_id UUID REFERENCES account_product_fee_versions(fee_version_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    base_amount NUMERIC(38, 8) NOT NULL CHECK (base_amount >= 0),
    fee_amount NUMERIC(38, 8) NOT NULL CHECK (fee_amount >= 0),
    status VARCHAR(16) NOT NULL CHECK (status = 'QUOTED'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT
);

CREATE FUNCTION fee_catalog_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Fee catalog history is immutable' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER fee_versions_no_update_delete BEFORE UPDATE OR DELETE ON account_product_fee_versions
    FOR EACH ROW EXECUTE FUNCTION fee_catalog_immutable();
CREATE TRIGGER fee_snapshots_no_update_delete BEFORE UPDATE OR DELETE ON customer_account_fee_snapshots
    FOR EACH ROW EXECUTE FUNCTION fee_catalog_immutable();
CREATE TRIGGER fee_exemptions_no_update_delete BEFORE UPDATE OR DELETE ON customer_account_fee_exemptions
    FOR EACH ROW EXECUTE FUNCTION fee_catalog_immutable();
CREATE TRIGGER fee_quotes_no_update_delete BEFORE UPDATE OR DELETE ON transaction_operation_fee_quotes
    FOR EACH ROW EXECUTE FUNCTION fee_catalog_immutable();

CREATE INDEX idx_fee_versions_lookup ON account_product_fee_versions(product_id, currency_code, channel_code, effective_from, effective_to);
CREATE INDEX idx_fee_snapshots_lookup ON customer_account_fee_snapshots(account_id, currency_code, channel_code);
