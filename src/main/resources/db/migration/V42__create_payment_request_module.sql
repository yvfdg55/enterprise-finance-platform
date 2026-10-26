INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition)
VALUES ('PAYMENT_REQUEST', 'CONFIDENTIAL', TRUE)
ON CONFLICT (category_code) DO NOTHING;

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:payments:requests:create')::uuid, 'payments:requests:create'),
    (md5('permission:payments:requests:read:own')::uuid, 'payments:requests:read:own'),
    (md5('permission:payments:requests:read:any')::uuid, 'payments:requests:read:any')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE payment_requests (
    payment_id UUID PRIMARY KEY,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    operation_id UUID REFERENCES transaction_engine_operations(operation_id) ON DELETE RESTRICT,
    amount NUMERIC(38, 8) NOT NULL CHECK (amount > 0 AND amount < 1000000000000000000000000000000),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    channel_code VARCHAR(64) NOT NULL CHECK (channel_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('INITIATED', 'PENDING', 'COMPLETED', 'DECLINED', 'CANCELLED', 'FAILED')),
    provider_code VARCHAR(64) NOT NULL CHECK (provider_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    provider_reference VARCHAR(128),
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    failure_code VARCHAR(64) CHECK (failure_code IS NULL OR failure_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    CHECK ((status IN ('INITIATED', 'PENDING', 'DECLINED', 'CANCELLED') AND completed_at IS NULL)
        OR (status = 'COMPLETED' AND completed_at IS NOT NULL AND failed_at IS NULL)
        OR (status = 'FAILED' AND failed_at IS NOT NULL AND failure_code IS NOT NULL AND completed_at IS NULL))
);

CREATE INDEX idx_payment_requests_account_created ON payment_requests(customer_account_id, created_at DESC);
CREATE INDEX idx_payment_requests_status_created ON payment_requests(status, created_at DESC);
