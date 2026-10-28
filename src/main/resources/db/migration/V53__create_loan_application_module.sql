-- Phase 6.1: loan application foundation.
-- This migration records an application and its approval boundary only;
-- disbursement, amortization and collections are deliberately separate phases.

INSERT INTO workflow_policies(
    policy_id, policy_code, request_type, resource_type, requester_authority, default_expiry_minutes
)
VALUES (
    md5('workflow-policy:LOAN_APPLICATION')::uuid,
    'LOAN_APPLICATION',
    'LOAN_APPLICATION',
    'LOAN_APPLICATION',
    'loans:apply',
    43200
)
ON CONFLICT (policy_code) DO NOTHING;

INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
VALUES (md5('workflow-policy:LOAN_APPLICATION')::uuid, 1, 'loans:approve')
ON CONFLICT (policy_id, step_order) DO NOTHING;

CREATE TABLE loan_applications (
    application_id UUID PRIMARY KEY,
    application_number VARCHAR(14) NOT NULL UNIQUE
        CHECK (application_number ~ '^LN[0-9]{12}$'),
    customer_profile_id UUID NOT NULL REFERENCES customer_profiles(id) ON DELETE RESTRICT,
    disbursement_account_id UUID REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    product_code VARCHAR(64) NOT NULL
        CHECK (product_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    requested_amount NUMERIC(38, 8) NOT NULL
        CHECK (requested_amount > 0 AND requested_amount < 1000000000000000000000000000000),
    term_months INTEGER NOT NULL CHECK (term_months BETWEEN 1 AND 600),
    purpose_code VARCHAR(64) NOT NULL
        CHECK (purpose_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    status VARCHAR(24) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED', 'CANCELLED')),
    workflow_request_id UUID UNIQUE,
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE
        CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL
        CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (status = 'DRAFT' OR workflow_request_id IS NOT NULL)
);

CREATE INDEX idx_loan_applications_customer_created
    ON loan_applications(customer_profile_id, created_at DESC);
CREATE INDEX idx_loan_applications_status_updated
    ON loan_applications(status, updated_at, application_id);
CREATE INDEX idx_loan_applications_workflow
    ON loan_applications(workflow_request_id)
    WHERE workflow_request_id IS NOT NULL;

CREATE FUNCTION loan_application_lifecycle_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    workflow_status VARCHAR(16);
    workflow_type VARCHAR(64);
    workflow_resource_type VARCHAR(64);
    workflow_resource_id UUID;
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.status IS DISTINCT FROM OLD.status
       AND NOT (
            (OLD.status = 'DRAFT' AND NEW.status = 'SUBMITTED')
         OR (OLD.status = 'SUBMITTED' AND NEW.status IN ('UNDER_REVIEW', 'CANCELLED'))
         OR (OLD.status = 'UNDER_REVIEW' AND NEW.status IN ('APPROVED', 'REJECTED', 'CANCELLED'))
       ) THEN
        RAISE EXCEPTION 'Invalid loan application lifecycle transition'
            USING ERRCODE = '23514';
    END IF;

    IF NEW.status <> 'DRAFT' AND NEW.workflow_request_id IS NULL THEN
        RAISE EXCEPTION 'A non-draft loan application requires a workflow request'
            USING ERRCODE = '23514';
    END IF;

    IF NEW.workflow_request_id IS NOT NULL THEN
        SELECT status, request_type, resource_type, resource_id
          INTO workflow_status, workflow_type, workflow_resource_type, workflow_resource_id
          FROM workflow_requests
         WHERE request_id = NEW.workflow_request_id;
        IF workflow_type IS DISTINCT FROM 'LOAN_APPLICATION'
           OR workflow_resource_type IS DISTINCT FROM 'LOAN_APPLICATION'
           OR workflow_resource_id IS DISTINCT FROM NEW.application_id THEN
            RAISE EXCEPTION 'Workflow request is not owned by this loan application'
                USING ERRCODE = '23514';
        END IF;
        IF NEW.status IN ('SUBMITTED', 'UNDER_REVIEW') AND workflow_status NOT IN ('PENDING', 'APPROVED') THEN
            RAISE EXCEPTION 'Loan application workflow is not actionable'
                USING ERRCODE = '23514';
        END IF;
        IF NEW.status = 'APPROVED' AND workflow_status IS DISTINCT FROM 'APPROVED' THEN
            RAISE EXCEPTION 'Loan application cannot be approved before workflow approval'
                USING ERRCODE = '23514';
        END IF;
        IF NEW.status = 'REJECTED' AND workflow_status NOT IN ('APPROVED', 'REJECTED') THEN
            RAISE EXCEPTION 'Loan application rejection requires a decided workflow'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER loan_application_lifecycle_guard
    BEFORE INSERT OR UPDATE ON loan_applications
    FOR EACH ROW EXECUTE FUNCTION loan_application_lifecycle_guard();

CREATE FUNCTION loan_application_immutable_fields() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.application_id <> OLD.application_id
       OR NEW.application_number <> OLD.application_number
       OR NEW.customer_profile_id <> OLD.customer_profile_id
       OR NEW.product_code <> OLD.product_code
       OR NEW.currency_code <> OLD.currency_code
       OR NEW.requested_amount <> OLD.requested_amount
       OR NEW.term_months <> OLD.term_months
       OR NEW.purpose_code <> OLD.purpose_code
       OR NEW.idempotency_key_hash <> OLD.idempotency_key_hash
       OR NEW.request_hash <> OLD.request_hash
       OR NEW.created_by_user_id <> OLD.created_by_user_id THEN
        RAISE EXCEPTION 'Loan application financial and identity fields are immutable'
            USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER loan_application_immutable_fields
    BEFORE UPDATE ON loan_applications
    FOR EACH ROW EXECUTE FUNCTION loan_application_immutable_fields();
