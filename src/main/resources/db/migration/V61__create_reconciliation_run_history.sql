CREATE TABLE reconciliation_runs (
    run_id UUID PRIMARY KEY,
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ NOT NULL,
    snapshot_at TIMESTAMPTZ NOT NULL,
    transaction_isolation VARCHAR(32) NOT NULL,
    transaction_read_only BOOLEAN NOT NULL,
    enabled_rule_count INTEGER NOT NULL CHECK (enabled_rule_count >= 0),
    query_count INTEGER NOT NULL CHECK (query_count >= 0),
    finding_count INTEGER NOT NULL CHECK (finding_count >= 0),
    clean_for_enabled_rules BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE reconciliation_findings (
    finding_id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES reconciliation_runs(run_id),
    detected_at TIMESTAMPTZ NOT NULL,
    rule_id VARCHAR(64) NOT NULL,
    discrepancy_code VARCHAR(128) NOT NULL,
    severity VARCHAR(32) NOT NULL,
    classification VARCHAR(64) NOT NULL,
    record_type VARCHAR(128) NOT NULL,
    record_id VARCHAR(256) NOT NULL,
    evidence TEXT NOT NULL,
    manual_investigation_required BOOLEAN NOT NULL,
    message_key VARCHAR(256) NOT NULL,
    explanation TEXT,
    UNIQUE (run_id, finding_id)
);

CREATE INDEX reconciliation_runs_finished_at_idx ON reconciliation_runs(finished_at DESC);
CREATE INDEX reconciliation_findings_run_id_idx ON reconciliation_findings(run_id);
CREATE INDEX reconciliation_findings_open_idx
    ON reconciliation_findings(discrepancy_code, severity)
    WHERE manual_investigation_required;
