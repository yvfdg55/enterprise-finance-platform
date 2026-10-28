-- Phase 6.3: explainable preliminary credit assessment and approval limits.
-- This is not a bureau decision or a regulatory credit model; it is a controlled
-- internal assessment boundary pending approved product and risk policies.

INSERT INTO identity_permissions(id, code)
VALUES
    (md5('permission:loans:apply')::uuid, 'loans:apply'),
    (md5('permission:loans:approve')::uuid, 'loans:approve'),
    (md5('permission:loans:read:own')::uuid, 'loans:read:own'),
    (md5('permission:loans:read:any')::uuid, 'loans:read:any'),
    (md5('permission:loans:assess')::uuid, 'loans:assess')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE loan_credit_assessments (
    assessment_id UUID PRIMARY KEY,
    application_id UUID NOT NULL UNIQUE REFERENCES loan_applications(application_id) ON DELETE RESTRICT,
    monthly_income NUMERIC(38, 8) NOT NULL CHECK (monthly_income > 0),
    monthly_obligations NUMERIC(38, 8) NOT NULL CHECK (monthly_obligations >= 0),
    requested_amount NUMERIC(38, 8) NOT NULL CHECK (requested_amount > 0),
    debt_to_income_ratio NUMERIC(12, 8) NOT NULL CHECK (debt_to_income_ratio >= 0 AND debt_to_income_ratio <= 100),
    score INTEGER NOT NULL CHECK (score BETWEEN 0 AND 100),
    risk_band VARCHAR(16) NOT NULL CHECK (risk_band IN ('LOW', 'MEDIUM', 'HIGH', 'DECLINE')),
    outcome VARCHAR(16) NOT NULL CHECK (outcome IN ('PASS', 'REFER', 'DECLINE')),
    approval_tier VARCHAR(24) NOT NULL CHECK (approval_tier IN ('STANDARD', 'SENIOR', 'CREDIT_COMMITTEE', 'NONE')),
    maximum_approved_amount NUMERIC(38, 8) NOT NULL CHECK (maximum_approved_amount >= 0),
    assessed_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    assessed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    rationale_code VARCHAR(64) NOT NULL CHECK (rationale_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    CHECK (maximum_approved_amount <= requested_amount OR outcome = 'PASS'),
    CHECK ((outcome = 'DECLINE' AND approval_tier = 'NONE' AND maximum_approved_amount = 0)
        OR (outcome <> 'DECLINE' AND approval_tier <> 'NONE'))
);

CREATE INDEX idx_loan_credit_assessments_outcome
    ON loan_credit_assessments(outcome, assessed_at DESC);

CREATE FUNCTION loan_application_credit_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    assessment_outcome VARCHAR(16);
    assessment_limit NUMERIC(38, 8);
BEGIN
    IF NEW.status = 'APPROVED' THEN
        SELECT outcome, maximum_approved_amount
          INTO assessment_outcome, assessment_limit
          FROM loan_credit_assessments
         WHERE application_id = NEW.application_id;
        IF assessment_outcome IS DISTINCT FROM 'PASS' OR assessment_limit IS NULL
           OR assessment_limit < NEW.requested_amount THEN
            RAISE EXCEPTION 'Loan application requires a passing credit assessment within its approval limit'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER loan_application_credit_guard
    BEFORE INSERT OR UPDATE ON loan_applications
    FOR EACH ROW EXECUTE FUNCTION loan_application_credit_guard();
