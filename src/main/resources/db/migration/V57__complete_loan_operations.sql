-- Phase 6.5: early settlement, rescheduling boundaries and delinquency classification.
INSERT INTO identity_permissions(id, code)
VALUES
 (md5('permission:loans:settle:early')::uuid, 'loans:settle:early'),
 (md5('permission:loans:reschedule')::uuid, 'loans:reschedule'),
 (md5('permission:loans:ledger:manage')::uuid, 'loans:ledger:manage')
ON CONFLICT (code) DO NOTHING;

ALTER TABLE loan_repayment_schedules
    ADD COLUMN superseded_at TIMESTAMPTZ,
    ADD COLUMN supersedes_schedule_id UUID REFERENCES loan_repayment_schedules(schedule_id) ON DELETE RESTRICT;
ALTER TABLE loan_repayment_schedules DROP CONSTRAINT loan_repayment_schedules_application_id_key;
CREATE UNIQUE INDEX uq_loan_active_schedule ON loan_repayment_schedules(application_id) WHERE superseded_at IS NULL;
CREATE INDEX idx_loan_schedule_active ON loan_repayment_schedules(application_id, superseded_at);

CREATE TABLE loan_early_settlements (
    settlement_id UUID PRIMARY KEY,
    application_id UUID NOT NULL UNIQUE REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    ledger_entry_id UUID NOT NULL UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    amount NUMERIC(38,8) NOT NULL CHECK (amount > 0),
    principal_amount NUMERIC(38,8) NOT NULL CHECK (principal_amount >= 0),
    interest_amount NUMERIC(38,8) NOT NULL CHECK (interest_amount >= 0),
    settled_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    settled_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT
);

CREATE TABLE loan_delinquency_status (
    application_id UUID PRIMARY KEY REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    days_past_due INTEGER NOT NULL CHECK (days_past_due >= 0),
    stage VARCHAR(16) NOT NULL CHECK (stage IN ('CURRENT','EARLY','WATCH','DEFAULT')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT
);
ALTER TABLE loan_delinquency_events ADD COLUMN days_past_due INTEGER CHECK (days_past_due >= 0);
ALTER TABLE loan_delinquency_events ADD COLUMN delinquency_stage VARCHAR(16) CHECK (delinquency_stage IN ('EARLY','WATCH','DEFAULT'));

CREATE TABLE loan_reschedule_events (
    reschedule_id UUID PRIMARY KEY,
    application_id UUID NOT NULL REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    old_schedule_id UUID NOT NULL REFERENCES loan_repayment_schedules(schedule_id) ON DELETE RESTRICT,
    new_schedule_id UUID NOT NULL UNIQUE REFERENCES loan_repayment_schedules(schedule_id) ON DELETE RESTRICT,
    reason_code VARCHAR(64) NOT NULL,
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
