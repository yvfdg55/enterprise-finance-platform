CREATE TABLE reconciliation_runs (
    run_id UUID PRIMARY KEY,
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ NOT NULL,
    transaction_isolation VARCHAR(64) NOT NULL,
    transaction_read_only BOOLEAN NOT NULL,
    snapshot_at TIMESTAMPTZ,
    enabled_rule_count INTEGER NOT NULL CHECK (enabled_rule_count >= 0),
    query_count INTEGER NOT NULL CHECK (query_count >= 0),
    finding_count INTEGER NOT NULL CHECK (finding_count >= 0),
    clean_for_enabled_rules BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE reconciliation_findings (
    finding_id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES reconciliation_runs(run_id) ON DELETE RESTRICT,
    detected_at TIMESTAMPTZ NOT NULL,
    rule_id VARCHAR(64) NOT NULL,
    discrepancy_code VARCHAR(128) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    classification VARCHAR(32) NOT NULL,
    record_type VARCHAR(128) NOT NULL,
    record_id VARCHAR(128) NOT NULL,
    evidence TEXT NOT NULL,
    manual_investigation_required BOOLEAN NOT NULL,
    message_key VARCHAR(160) NOT NULL,
    explanation TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (run_id, rule_id, discrepancy_code, record_type, record_id)
);

CREATE INDEX idx_reconciliation_runs_finished ON reconciliation_runs(finished_at DESC);
CREATE INDEX idx_reconciliation_findings_run ON reconciliation_findings(run_id, detected_at);
CREATE INDEX idx_reconciliation_findings_open ON reconciliation_findings(manual_investigation_required, detected_at)
    WHERE manual_investigation_required;

CREATE FUNCTION reconciliation_history_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Reconciliation history is append-only' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER reconciliation_runs_no_update_delete
    BEFORE UPDATE OR DELETE ON reconciliation_runs
    FOR EACH ROW EXECUTE FUNCTION reconciliation_history_immutable();
CREATE TRIGGER reconciliation_findings_no_update_delete
    BEFORE UPDATE OR DELETE ON reconciliation_findings
    FOR EACH ROW EXECUTE FUNCTION reconciliation_history_immutable();
