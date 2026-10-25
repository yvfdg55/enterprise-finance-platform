INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:operations:eod:start')::uuid, 'operations:eod:start'),
    (md5('permission:operations:eod:read')::uuid, 'operations:eod:read')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE daily_closure_runs (
    run_id UUID PRIMARY KEY,
    business_date DATE NOT NULL UNIQUE,
    timezone VARCHAR(64) NOT NULL,
    cutoff_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('REQUESTED','RUNNING','COMPLETED','FAILED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    failure_code VARCHAR(64),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((status = 'REQUESTED' AND started_at IS NULL AND completed_at IS NULL)
        OR (status = 'RUNNING' AND started_at IS NOT NULL AND completed_at IS NULL)
        OR (status = 'COMPLETED' AND started_at IS NOT NULL AND completed_at IS NOT NULL AND failure_code IS NULL)
        OR (status = 'FAILED' AND started_at IS NOT NULL AND completed_at IS NOT NULL AND failure_code IS NOT NULL))
);

CREATE TABLE daily_closure_steps (
    step_id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES daily_closure_runs(run_id) ON DELETE RESTRICT,
    step_code VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING','RUNNING','COMPLETED','FAILED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    failure_code VARCHAR(64),
    evidence VARCHAR(2000),
    UNIQUE(run_id, step_code),
    CHECK ((status = 'PENDING' AND started_at IS NULL AND completed_at IS NULL)
        OR (status = 'RUNNING' AND started_at IS NOT NULL AND completed_at IS NULL)
        OR (status = 'COMPLETED' AND started_at IS NOT NULL AND completed_at IS NOT NULL AND failure_code IS NULL)
        OR (status = 'FAILED' AND started_at IS NOT NULL AND completed_at IS NOT NULL AND failure_code IS NOT NULL))
);
CREATE INDEX idx_daily_closure_steps_run ON daily_closure_steps(run_id, step_code);
