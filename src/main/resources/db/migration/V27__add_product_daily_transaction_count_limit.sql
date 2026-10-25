ALTER TABLE account_products
    ADD COLUMN daily_transaction_count_limit INTEGER,
    ADD CONSTRAINT account_products_daily_transaction_count_limit_check
        CHECK (daily_transaction_count_limit IS NULL OR daily_transaction_count_limit >= 0);

ALTER TABLE customer_account_product_snapshots
    ADD COLUMN daily_transaction_count_limit INTEGER,
    ADD CONSTRAINT snapshots_daily_transaction_count_limit_check
        CHECK (daily_transaction_count_limit IS NULL OR daily_transaction_count_limit >= 0);
