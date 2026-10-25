ALTER TABLE account_products
    ADD COLUMN daily_credit_limit NUMERIC(38, 8),
    ADD COLUMN daily_debit_limit NUMERIC(38, 8),
    ADD CONSTRAINT account_products_daily_credit_limit_check
        CHECK (daily_credit_limit IS NULL OR (daily_credit_limit >= 0 AND daily_credit_limit < 1000000000000000000000000000000)),
    ADD CONSTRAINT account_products_daily_debit_limit_check
        CHECK (daily_debit_limit IS NULL OR (daily_debit_limit >= 0 AND daily_debit_limit < 1000000000000000000000000000000));

ALTER TABLE customer_account_product_snapshots
    ADD COLUMN daily_credit_limit NUMERIC(38, 8),
    ADD COLUMN daily_debit_limit NUMERIC(38, 8),
    ADD CONSTRAINT snapshots_daily_credit_limit_check
        CHECK (daily_credit_limit IS NULL OR (daily_credit_limit >= 0 AND daily_credit_limit < 1000000000000000000000000000000)),
    ADD CONSTRAINT snapshots_daily_debit_limit_check
        CHECK (daily_debit_limit IS NULL OR (daily_debit_limit >= 0 AND daily_debit_limit < 1000000000000000000000000000000));
