INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition)
VALUES
    ('LOAN_OFFER', 'HIGHLY_SENSITIVE', TRUE),
    ('LOAN_CONTRACT', 'HIGHLY_SENSITIVE', TRUE),
    ('LOAN_REPAYMENT', 'HIGHLY_SENSITIVE', TRUE)
ON CONFLICT (category_code) DO NOTHING;

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:loans:offer:create')::uuid, 'loans:offer:create'),
    (md5('permission:loans:offer:approve')::uuid, 'loans:offer:approve'),
    (md5('permission:loans:contract:accept:own')::uuid, 'loans:contract:accept:own'),
    (md5('permission:loans:simulate:disburse')::uuid, 'loans:simulate:disburse'),
    (md5('permission:loans:simulate:repay:own')::uuid, 'loans:simulate:repay:own'),
    (md5('permission:loans:simulate:repay:any')::uuid, 'loans:simulate:repay:any'),
    (md5('permission:loans:simulate:read:any')::uuid, 'loans:simulate:read:any'),
    (md5('permission:loans:simulate:reverse')::uuid, 'loans:simulate:reverse'),
    (md5('permission:loans:products:manage')::uuid, 'loans:products:manage')
ON CONFLICT (code) DO NOTHING;

INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes, enabled)
VALUES (
    md5('workflow-policy:LOAN_OFFER_APPROVAL')::uuid,
    'LOAN_OFFER_APPROVAL', 'LOAN_OFFER_APPROVAL', 'LOAN_OFFER',
    'loans:offer:create', 10080, TRUE)
ON CONFLICT (policy_code) DO NOTHING;

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
VALUES (md5('workflow-policy:LOAN_OFFER_APPROVAL')::uuid, 1, 'loans:offer:approve')
ON CONFLICT (policy_id, step_order) DO NOTHING;

CREATE TABLE loan_demo_products (
    product_code VARCHAR(48) NOT NULL,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    currency_code VARCHAR(3) NOT NULL CHECK (currency_code ~ '^[A-Z]{3}$'),
    minimum_principal NUMERIC(19,2) NOT NULL CHECK (minimum_principal > 0),
    maximum_principal NUMERIC(19,2) NOT NULL CHECK (maximum_principal >= minimum_principal),
    minimum_term_months INTEGER NOT NULL CHECK (minimum_term_months BETWEEN 1 AND 360),
    maximum_term_months INTEGER NOT NULL CHECK (maximum_term_months BETWEEN minimum_term_months AND 360),
    annual_rate NUMERIC(10,8) NOT NULL CHECK (annual_rate >= 0 AND annual_rate <= 1),
    origination_fee_rate NUMERIC(10,8) NOT NULL CHECK (origination_fee_rate >= 0 AND origination_fee_rate < 1),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    demo_only BOOLEAN NOT NULL DEFAULT TRUE CHECK (demo_only = TRUE),
    configuration_reference VARCHAR(96) NOT NULL CHECK (configuration_reference = 'NON_PRODUCTION_DEMO_ASSUMPTION'),
    created_by_user_id UUID REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (product_code, version_no),
    CHECK (product_code ~ '^[A-Z][A-Z0-9_-]{0,47}$')
);

-- Explicit example values only: nominal 12% APR, 0% origination fee, USD, 3-24 months, $100-$10,000.
-- This product is never suitable for a real financial institution or production offer.
INSERT INTO loan_demo_products(product_code, version_no, currency_code, minimum_principal,
    maximum_principal, minimum_term_months, maximum_term_months, annual_rate, origination_fee_rate,
    active, demo_only, configuration_reference)
VALUES ('DEMO_USD_FIXED_V1', 1, 'USD', 100.00, 10000.00, 3, 24, 0.12000000, 0.00000000,
    TRUE, TRUE, 'NON_PRODUCTION_DEMO_ASSUMPTION')
ON CONFLICT (product_code, version_no) DO NOTHING;

CREATE TABLE loan_offers (
    offer_id UUID PRIMARY KEY,
    loan_application_id UUID NOT NULL REFERENCES loan_applications(loan_application_id) ON DELETE RESTRICT,
    owner_identity_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    product_code VARCHAR(48) NOT NULL,
    product_version INTEGER NOT NULL,
    workflow_request_id UUID NOT NULL REFERENCES workflow_requests(request_id) ON DELETE RESTRICT UNIQUE,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    principal_amount NUMERIC(19,2) NOT NULL CHECK (principal_amount > 0),
    annual_rate NUMERIC(10,8) NOT NULL CHECK (annual_rate >= 0 AND annual_rate <= 1),
    origination_fee_amount NUMERIC(19,2) NOT NULL CHECK (origination_fee_amount >= 0),
    net_disbursement_amount NUMERIC(19,2) NOT NULL CHECK (net_disbursement_amount > 0),
    term_months INTEGER NOT NULL CHECK (term_months BETWEEN 1 AND 360),
    monthly_payment NUMERIC(19,2) NOT NULL CHECK (monthly_payment > 0),
    total_interest NUMERIC(19,2) NOT NULL CHECK (total_interest >= 0),
    total_repayment NUMERIC(19,2) NOT NULL CHECK (total_repayment >= principal_amount),
    valid_until TIMESTAMPTZ NOT NULL,
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (product_code, product_version) REFERENCES loan_demo_products(product_code, version_no) ON DELETE RESTRICT
);
CREATE INDEX idx_loan_offers_owner_created ON loan_offers(owner_identity_user_id, created_at DESC);

CREATE TABLE loan_offer_installments (
    offer_id UUID NOT NULL REFERENCES loan_offers(offer_id) ON DELETE RESTRICT,
    installment_no INTEGER NOT NULL CHECK (installment_no BETWEEN 1 AND 360),
    due_date DATE NOT NULL,
    principal_due NUMERIC(19,2) NOT NULL CHECK (principal_due > 0),
    interest_due NUMERIC(19,2) NOT NULL CHECK (interest_due >= 0),
    PRIMARY KEY (offer_id, installment_no)
);

CREATE FUNCTION loan_reject_immutable_terms_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Loan product versions, offers and offered schedules are immutable'
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER loan_demo_products_immutable
    BEFORE UPDATE OR DELETE ON loan_demo_products
    FOR EACH ROW EXECUTE FUNCTION loan_reject_immutable_terms_change();
CREATE TRIGGER loan_offers_immutable
    BEFORE UPDATE OR DELETE ON loan_offers
    FOR EACH ROW EXECUTE FUNCTION loan_reject_immutable_terms_change();
CREATE TRIGGER loan_offer_installments_immutable
    BEFORE UPDATE OR DELETE ON loan_offer_installments
    FOR EACH ROW EXECUTE FUNCTION loan_reject_immutable_terms_change();

CREATE TABLE loan_contracts (
    contract_id UUID PRIMARY KEY,
    offer_id UUID NOT NULL REFERENCES loan_offers(offer_id) ON DELETE RESTRICT UNIQUE,
    loan_application_id UUID NOT NULL REFERENCES loan_applications(loan_application_id) ON DELETE RESTRICT UNIQUE,
    owner_identity_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    principal_amount NUMERIC(19,2) NOT NULL CHECK (principal_amount > 0),
    outstanding_principal NUMERIC(19,2) NOT NULL CHECK (outstanding_principal >= 0 AND outstanding_principal <= principal_amount),
    annual_rate NUMERIC(10,8) NOT NULL CHECK (annual_rate >= 0 AND annual_rate <= 1),
    origination_fee_amount NUMERIC(19,2) NOT NULL CHECK (origination_fee_amount >= 0),
    monthly_payment NUMERIC(19,2) NOT NULL CHECK (monthly_payment > 0),
    term_months INTEGER NOT NULL CHECK (term_months BETWEEN 1 AND 360),
    status VARCHAR(16) NOT NULL CHECK (status IN ('SIGNED', 'ACTIVE', 'PAID', 'CANCELLED')),
    disbursement_ledger_entry_id UUID UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    acceptance_idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (acceptance_idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    acceptance_request_hash CHAR(64) NOT NULL CHECK (acceptance_request_hash ~ '^[0-9a-f]{64}$'),
    accepted_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    accepted_at TIMESTAMPTZ NOT NULL,
    disbursed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((status = 'SIGNED' AND disbursement_ledger_entry_id IS NULL AND disbursed_at IS NULL)
        OR (status IN ('ACTIVE', 'PAID') AND disbursement_ledger_entry_id IS NOT NULL AND disbursed_at IS NOT NULL)
        OR status = 'CANCELLED')
);
CREATE INDEX idx_loan_contracts_owner_status ON loan_contracts(owner_identity_user_id, status);

CREATE TABLE loan_installments (
    installment_id UUID PRIMARY KEY,
    contract_id UUID NOT NULL REFERENCES loan_contracts(contract_id) ON DELETE RESTRICT,
    installment_no INTEGER NOT NULL CHECK (installment_no BETWEEN 1 AND 360),
    due_date DATE NOT NULL,
    principal_due NUMERIC(19,2) NOT NULL CHECK (principal_due > 0),
    interest_due NUMERIC(19,2) NOT NULL CHECK (interest_due >= 0),
    principal_paid NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (principal_paid >= 0 AND principal_paid <= principal_due),
    interest_paid NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (interest_paid >= 0 AND interest_paid <= interest_due),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'PARTIAL', 'PAID', 'OVERDUE', 'CANCELLED')),
    UNIQUE (contract_id, installment_no)
);
CREATE INDEX idx_loan_installments_due ON loan_installments(contract_id, due_date, installment_no);

CREATE TABLE loan_repayments (
    repayment_id UUID PRIMARY KEY,
    contract_id UUID NOT NULL REFERENCES loan_contracts(contract_id) ON DELETE RESTRICT,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    requested_amount NUMERIC(19,2) NOT NULL CHECK (requested_amount > 0),
    principal_amount NUMERIC(19,2) NOT NULL CHECK (principal_amount >= 0),
    interest_amount NUMERIC(19,2) NOT NULL CHECK (interest_amount >= 0),
    early_payoff BOOLEAN NOT NULL DEFAULT FALSE,
    ledger_entry_id UUID NOT NULL UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (requested_amount = principal_amount + interest_amount)
);
CREATE INDEX idx_loan_repayments_contract_created ON loan_repayments(contract_id, created_at);

CREATE TABLE loan_repayment_installment_snapshots (
    repayment_id UUID NOT NULL REFERENCES loan_repayments(repayment_id) ON DELETE RESTRICT,
    installment_id UUID NOT NULL REFERENCES loan_installments(installment_id) ON DELETE RESTRICT,
    previous_principal_paid NUMERIC(19,2) NOT NULL CHECK (previous_principal_paid >= 0),
    previous_interest_paid NUMERIC(19,2) NOT NULL CHECK (previous_interest_paid >= 0),
    previous_status VARCHAR(16) NOT NULL CHECK (previous_status IN ('PENDING','PARTIAL','PAID','OVERDUE','CANCELLED')),
    PRIMARY KEY (repayment_id, installment_id)
);

CREATE TABLE loan_repayment_reversals (
    reversal_id UUID PRIMARY KEY,
    repayment_id UUID NOT NULL UNIQUE REFERENCES loan_repayments(repayment_id) ON DELETE RESTRICT,
    contract_id UUID NOT NULL REFERENCES loan_contracts(contract_id) ON DELETE RESTRICT,
    ledger_entry_id UUID NOT NULL UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE loan_disbursement_reversals (
    reversal_id UUID PRIMARY KEY,
    contract_id UUID NOT NULL UNIQUE REFERENCES loan_contracts(contract_id) ON DELETE RESTRICT,
    original_ledger_entry_id UUID NOT NULL REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    reversal_ledger_entry_id UUID NOT NULL UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
