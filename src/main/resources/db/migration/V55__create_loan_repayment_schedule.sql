-- Phase 6.4a: approved loan terms and repayment schedule.
-- No funds are disbursed by this migration; disbursement remains a separate ledger phase.

INSERT INTO identity_permissions(id, code)
VALUES
    (md5('permission:loans:approve')::uuid, 'loans:approve'),
    (md5('permission:loans:schedule:create')::uuid, 'loans:schedule:create'),
    (md5('permission:loans:schedule:read:own')::uuid, 'loans:schedule:read:own'),
    (md5('permission:loans:schedule:read:any')::uuid, 'loans:schedule:read:any')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE loan_repayment_schedules (
    schedule_id UUID PRIMARY KEY,
    application_id UUID NOT NULL UNIQUE REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    principal_amount NUMERIC(38, 8) NOT NULL CHECK (principal_amount > 0),
    annual_interest_rate_bps INTEGER NOT NULL CHECK (annual_interest_rate_bps BETWEEN 0 AND 5000),
    installment_count INTEGER NOT NULL CHECK (installment_count BETWEEN 1 AND 600),
    first_due_date DATE NOT NULL,
    total_interest NUMERIC(38, 8) NOT NULL CHECK (total_interest >= 0),
    total_payable NUMERIC(38, 8) NOT NULL CHECK (total_payable >= principal_amount),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE loan_repayment_installments (
    installment_id UUID PRIMARY KEY,
    schedule_id UUID NOT NULL REFERENCES loan_repayment_schedules(schedule_id) ON DELETE RESTRICT,
    installment_number INTEGER NOT NULL CHECK (installment_number BETWEEN 1 AND 600),
    due_date DATE NOT NULL,
    principal_due NUMERIC(38, 8) NOT NULL CHECK (principal_due > 0),
    interest_due NUMERIC(38, 8) NOT NULL CHECK (interest_due >= 0),
    total_due NUMERIC(38, 8) NOT NULL CHECK (total_due = principal_due + interest_due),
    status VARCHAR(16) NOT NULL DEFAULT 'DUE' CHECK (status IN ('DUE', 'PARTIALLY_PAID', 'PAID', 'OVERDUE', 'WAIVED')),
    paid_at TIMESTAMPTZ,
    UNIQUE (schedule_id, installment_number),
    UNIQUE (schedule_id, due_date)
);

CREATE INDEX idx_loan_installments_due ON loan_repayment_installments(status, due_date);
CREATE INDEX idx_loan_installments_schedule ON loan_repayment_installments(schedule_id, installment_number);

CREATE FUNCTION loan_schedule_approved_application_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    application_status VARCHAR(24);
BEGIN
    SELECT status INTO application_status FROM loan_applications WHERE application_id = NEW.application_id;
    IF application_status IS DISTINCT FROM 'APPROVED' THEN
        RAISE EXCEPTION 'A repayment schedule requires an approved loan application'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER loan_schedule_approved_application_guard
    BEFORE INSERT ON loan_repayment_schedules
    FOR EACH ROW EXECUTE FUNCTION loan_schedule_approved_application_guard();
