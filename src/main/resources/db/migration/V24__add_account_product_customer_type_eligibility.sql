-- An empty eligibility set means the product is available to all customer types.
-- Once configured, only listed customer types may open the product.
CREATE TABLE account_product_customer_types (
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    customer_type VARCHAR(16) NOT NULL CHECK (customer_type IN ('INDIVIDUAL', 'COMPANY')),
    PRIMARY KEY (product_id, customer_type)
);

CREATE INDEX idx_account_product_customer_types_type
    ON account_product_customer_types(customer_type, product_id);

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:products:eligibility:update')::uuid,
     'accounts:products:eligibility:update');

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
       OR (
            EXISTS (SELECT 1 FROM account_product_customer_types e WHERE e.product_id = NEW.product_id)
            AND NOT EXISTS (
                SELECT 1 FROM account_product_customer_types e
                WHERE e.product_id = NEW.product_id AND e.customer_type = NEW.account_type
            )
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
        RAISE EXCEPTION 'Customer account is missing an eligible profile, approved opening, ledger mapping, active product, or product customer eligibility'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
