CREATE TABLE platform_migration_probe (
    id SMALLINT PRIMARY KEY,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_platform_migration_probe_id CHECK (id = 1)
);
