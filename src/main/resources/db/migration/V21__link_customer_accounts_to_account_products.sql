-- Product linkage is optional for historical accounts during the compatibility phase.
ALTER TABLE customer_accounts
    ADD COLUMN product_id UUID NULL;

ALTER TABLE customer_accounts
    ADD CONSTRAINT fk_customer_accounts_product
    FOREIGN KEY (product_id)
    REFERENCES account_products(product_id)
    ON DELETE RESTRICT;

CREATE INDEX idx_customer_accounts_product
    ON customer_accounts(product_id);
