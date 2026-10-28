-- Phase 6.4b: atomic disbursement, installment collections and delinquency.
INSERT INTO identity_permissions(id, code)
VALUES
 (md5('permission:loans:disburse')::uuid, 'loans:disburse'),
 (md5('permission:loans:collect')::uuid, 'loans:collect'),
 (md5('permission:loans:delinquency:manage')::uuid, 'loans:delinquency:manage'),
 (md5('permission:loans:collection:read:any')::uuid, 'loans:collection:read:any')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE loan_ledger_account_mappings (
    product_code VARCHAR(64) NOT NULL,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    loan_asset_account_id UUID NOT NULL REFERENCES ledger_accounts(account_id) ON DELETE RESTRICT,
    interest_income_account_id UUID REFERENCES ledger_accounts(account_id) ON DELETE RESTRICT,
    configured_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    configured_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (product_code, currency_code),
    UNIQUE (loan_asset_account_id, currency_code)
);

CREATE TABLE loan_disbursements (
    disbursement_id UUID PRIMARY KEY,
    application_id UUID NOT NULL UNIQUE REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    loan_asset_account_id UUID NOT NULL REFERENCES ledger_accounts(account_id) ON DELETE RESTRICT,
    ledger_entry_id UUID NOT NULL UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    amount NUMERIC(38,8) NOT NULL CHECK (amount > 0),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE loan_installment_payments (
    payment_id UUID PRIMARY KEY,
    application_id UUID NOT NULL REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    installment_id UUID NOT NULL REFERENCES loan_repayment_installments(installment_id) ON DELETE RESTRICT,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    ledger_entry_id UUID NOT NULL UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    amount NUMERIC(38,8) NOT NULL CHECK (amount > 0),
    principal_amount NUMERIC(38,8) NOT NULL CHECK (principal_amount >= 0),
    interest_amount NUMERIC(38,8) NOT NULL CHECK (interest_amount >= 0),
    paid_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (installment_id, ledger_entry_id)
);
CREATE INDEX idx_loan_payments_application ON loan_installment_payments(application_id, paid_at);

CREATE TABLE loan_delinquency_events (
    delinquency_event_id UUID PRIMARY KEY,
    application_id UUID NOT NULL REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    installment_id UUID NOT NULL REFERENCES loan_repayment_installments(installment_id) ON DELETE RESTRICT,
    event_date DATE NOT NULL,
    event_type VARCHAR(24) NOT NULL CHECK (event_type IN ('OVERDUE','DEFAULT_NOTICE')),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (installment_id, event_date, event_type)
);

CREATE FUNCTION loan_payment_total_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE paid NUMERIC(38,8);
BEGIN
 SELECT COALESCE(SUM(amount),0) INTO paid FROM loan_installment_payments
 WHERE installment_id = NEW.installment_id AND payment_id <> NEW.payment_id;
 IF paid + NEW.amount > (SELECT total_due FROM loan_repayment_installments WHERE installment_id = NEW.installment_id) THEN
   RAISE EXCEPTION 'Loan installment payment exceeds amount due' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER loan_payment_total_guard BEFORE INSERT ON loan_installment_payments
FOR EACH ROW EXECUTE FUNCTION loan_payment_total_guard();
