-- New accounts must name an active product compatible with their currency.
-- Existing historical rows are not changed and may retain product_id = NULL.
CREATE OR REPLACE FUNCTION customer_account_insert_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status <> 'PENDING_ACTIVATION' OR NEW.last_workflow_request_id <> NEW.open_workflow_request_id
       OR NEW.product_id IS NULL
       OR NOT EXISTS (
            SELECT 1
            FROM account_products p
            JOIN account_product_currencies c ON c.product_id = p.product_id
            WHERE p.product_id = NEW.product_id
              AND p.status = 'ACTIVE'
              AND c.currency_code = NEW.base_currency
       )
       OR NOT EXISTS (
            SELECT 1 FROM workflow_requests w
            WHERE w.request_id = NEW.open_workflow_request_id
              AND w.request_type = 'ACCOUNT_OPEN'
              AND w.resource_type = 'CUSTOMER_PROFILE'
              AND w.resource_id = NEW.customer_profile_id
              AND w.status = 'APPROVED'
       )
       OR NOT EXISTS (
            SELECT 1 FROM customer_profiles p JOIN identity_users u ON u.id = p.identity_user_id
            WHERE p.id = NEW.customer_profile_id AND p.customer_type = NEW.account_type AND u.status = 'ACTIVE'
       )
       OR NOT EXISTS (
            SELECT 1 FROM customer_account_ledger_mappings m
            WHERE m.account_type = NEW.account_type AND m.currency_code = NEW.base_currency
              AND m.ledger_control_account_id = NEW.ledger_control_account_id
       ) THEN
        RAISE EXCEPTION 'Customer account is missing an eligible profile, approved opening, ledger mapping, or active product'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
