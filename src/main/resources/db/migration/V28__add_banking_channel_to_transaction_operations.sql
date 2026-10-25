ALTER TABLE transaction_engine_operations
    ADD COLUMN channel_code VARCHAR(20) NOT NULL DEFAULT 'INTERNAL';

ALTER TABLE transaction_engine_operations
    ADD CONSTRAINT transaction_engine_operations_channel_code_ck
    CHECK (channel_code IN ('BRANCH', 'ATM', 'MOBILE', 'INTERNET', 'POS', 'CALL_CENTER', 'INTERNAL'));

CREATE INDEX idx_transaction_engine_operations_channel_created
    ON transaction_engine_operations (channel_code, created_at);
