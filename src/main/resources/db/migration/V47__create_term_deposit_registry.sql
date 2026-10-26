INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition)
VALUES ('TERM_DEPOSIT', 'CONFIDENTIAL', TRUE)
ON CONFLICT (category_code) DO NOTHING;

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:deposits:create:own')::uuid, 'deposits:create:own'),
    (md5('permission:deposits:create:any')::uuid, 'deposits:create:any'),
    (md5('permission:deposits:read:own')::uuid, 'deposits:read:own'),
    (md5('permission:deposits:read:any')::uuid, 'deposits:read:any')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE term_deposits (
    deposit_id UUID PRIMARY KEY,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    owner_identity_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    rate_version_id UUID NOT NULL REFERENCES account_product_interest_rate_versions(rate_version_id) ON DELETE RESTRICT,
    principal_amount NUMERIC(38, 8) NOT NULL CHECK (principal_amount > 0),
    annual_rate NUMERIC(20, 12) NOT NULL CHECK (annual_rate >= 0),
    day_count_basis VARCHAR(16) NOT NULL CHECK (day_count_basis IN ('ACTUAL_365', 'ACTUAL_366', 'THIRTY_360')),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    term_days INTEGER NOT NULL CHECK (term_days BETWEEN 1 AND 3650),
    start_date DATE NOT NULL,
    maturity_date DATE NOT NULL CHECK (maturity_date > start_date),
    status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'ACTIVE', 'MATURED', 'CANCELLED')),
    funding_state VARCHAR(16) NOT NULL DEFAULT 'UNFUNDED' CHECK (funding_state IN ('UNFUNDED', 'FUNDED')),
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((status = 'DRAFT' AND funding_state = 'UNFUNDED') OR (status <> 'DRAFT' AND funding_state = 'FUNDED'))
);

CREATE INDEX idx_term_deposits_owner ON term_deposits(owner_identity_user_id, created_at DESC);
CREATE INDEX idx_term_deposits_account ON term_deposits(customer_account_id, maturity_date);
CREATE INDEX idx_term_deposits_maturity ON term_deposits(status, maturity_date);
