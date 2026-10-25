ALTER TABLE account_products
    ADD COLUMN monthly_credit_limit NUMERIC(38, 8),
    ADD COLUMN monthly_debit_limit NUMERIC(38, 8),
    ADD COLUMN monthly_transaction_count_limit INTEGER,
    ADD CONSTRAINT account_products_monthly_credit_limit_check
        CHECK (monthly_credit_limit IS NULL OR (monthly_credit_limit >= 0 AND monthly_credit_limit < 1000000000000000000000000000000)),
    ADD CONSTRAINT account_products_monthly_debit_limit_check
        CHECK (monthly_debit_limit IS NULL OR (monthly_debit_limit >= 0 AND monthly_debit_limit < 1000000000000000000000000000000)),
    ADD CONSTRAINT account_products_monthly_transaction_count_limit_check
        CHECK (monthly_transaction_count_limit IS NULL OR monthly_transaction_count_limit >= 0);

ALTER TABLE customer_account_product_snapshots
    ADD COLUMN monthly_credit_limit NUMERIC(38, 8),
    ADD COLUMN monthly_debit_limit NUMERIC(38, 8),
    ADD COLUMN monthly_transaction_count_limit INTEGER,
    ADD CONSTRAINT snapshots_monthly_credit_limit_check
        CHECK (monthly_credit_limit IS NULL OR (monthly_credit_limit >= 0 AND monthly_credit_limit < 1000000000000000000000000000000)),
    ADD CONSTRAINT snapshots_monthly_debit_limit_check
        CHECK (monthly_debit_limit IS NULL OR (monthly_debit_limit >= 0 AND monthly_debit_limit < 1000000000000000000000000000000)),
    ADD CONSTRAINT snapshots_monthly_transaction_count_limit_check
        CHECK (monthly_transaction_count_limit IS NULL OR monthly_transaction_count_limit >= 0);

CREATE INDEX idx_customer_account_movements_monthly_usage
    ON customer_account_ledger_movements(account_id, currency_code, ledger_entry_id);
