CREATE TABLE customer_profiles (
    id UUID PRIMARY KEY,
    identity_user_id UUID NOT NULL UNIQUE REFERENCES identity_users(id) ON DELETE RESTRICT,
    customer_type VARCHAR(16) NOT NULL CHECK (customer_type IN ('INDIVIDUAL', 'COMPANY')),
    profile_status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
        CHECK (profile_status IN ('DRAFT', 'ACTIVE', 'INACTIVE')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE individual_customer_details (
    customer_profile_id UUID PRIMARY KEY REFERENCES customer_profiles(id) ON DELETE CASCADE,
    given_name VARCHAR(100) NOT NULL,
    family_name VARCHAR(100) NOT NULL
);

CREATE TABLE company_customer_details (
    customer_profile_id UUID PRIMARY KEY REFERENCES customer_profiles(id) ON DELETE CASCADE,
    legal_name VARCHAR(200) NOT NULL,
    display_name VARCHAR(200)
);

CREATE INDEX idx_customer_profiles_status_created
    ON customer_profiles(profile_status, created_at DESC);
