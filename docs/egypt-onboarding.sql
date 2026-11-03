-- Egypt onboarding template.
-- This file is intentionally not a Flyway migration and is never executed automatically.
-- Run only through an approved operational change after creating an ACTIVE operator identity.
-- Replace :actor_id with the UUID of the authorized approver.

BEGIN;

-- Reference fact: Egypt / Egyptian Pound / EGP / ISO numeric 818 / minor unit 2.
-- Source records are documented in EGYPT_BANKING_READINESS.md.
INSERT INTO ledger_currency_reference_catalog(
    currency_code, numeric_code, currency_name_en, currency_name_ar, fraction_digits,
    source_name, source_version, lifecycle_status, created_by_user_id
)
VALUES (
    'EGP', 818, 'Egyptian Pound', 'الجنيه المصري', 2,
    'Central Bank of Egypt and SIX ISO 4217', 'CBE exchange-rates page + current ISO 4217 List One verified 2026-11-03',
    'PROPOSED', :actor_id
)
ON CONFLICT (currency_code) DO NOTHING;

-- Approve only after accounting and product sign-off. This statement is deliberately separate.
-- UPDATE ledger_currency_reference_catalog
-- SET lifecycle_status = 'APPROVED', approved_by_user_id = :actor_id, approved_at = CURRENT_TIMESTAMP
-- WHERE currency_code = 'EGP' AND lifecycle_status = 'PROPOSED';

-- Create a proposed chart release only after the institution supplies the actual chart version.
-- INSERT INTO ledger_chart_of_accounts_releases(
--     release_id, version_code, source_name, source_version, lifecycle_status, created_by_user_id
-- ) VALUES (
--     gen_random_uuid(), 'EG-BANK-COA-001', 'Institution-approved Egyptian chart of accounts',
--     'REPLACE-WITH-APPROVED-VERSION', 'PROPOSED', :actor_id
-- );

-- Activate a chart release only after accounting, risk, compliance, product, and legal approval.
-- UPDATE ledger_chart_of_accounts_releases
-- SET lifecycle_status = 'APPROVED', approved_by_user_id = :actor_id, approved_at = CURRENT_TIMESTAMP
-- WHERE version_code = 'EG-BANK-COA-001' AND lifecycle_status = 'PROPOSED';

COMMIT;
