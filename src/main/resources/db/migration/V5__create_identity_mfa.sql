CREATE TABLE identity_mfa_factors (
    user_id UUID PRIMARY KEY REFERENCES identity_users(id) ON DELETE CASCADE,
    secret_ciphertext VARCHAR(2048) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'ENABLED')),
    last_accepted_counter BIGINT,
    pending_expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE identity_mfa_recovery_codes (
    user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE CASCADE,
    code_hash CHAR(43) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, code_hash)
);
