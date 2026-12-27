CREATE TABLE IF NOT EXISTS support_cases (
    id UUID PRIMARY KEY,
    reporter_user_id UUID NOT NULL,
    reporter_role VARCHAR(32) NOT NULL,
    ride_id UUID NULL,
    category VARCHAR(64) NOT NULL,
    subject VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    priority VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    assigned_agent_id UUID NULL,
    resolution_note TEXT NULL,
    idempotency_key VARCHAR(128) NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    resolved_at TIMESTAMP WITH TIME ZONE NULL,
    closed_at TIMESTAMP WITH TIME ZONE NULL
);

CREATE INDEX IF NOT EXISTS idx_support_cases_reporter ON support_cases (reporter_user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_support_cases_status ON support_cases (status, created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS uq_support_cases_reporter_idem
    ON support_cases (reporter_user_id, idempotency_key);

CREATE TABLE IF NOT EXISTS support_case_notes (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES support_cases(id) ON DELETE CASCADE,
    author_user_id UUID NOT NULL,
    author_role VARCHAR(32) NOT NULL,
    note TEXT NOT NULL,
    internal_only BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_support_case_notes_case ON support_case_notes (case_id, created_at ASC);

CREATE TABLE IF NOT EXISTS ops_audit_logs (
    id UUID PRIMARY KEY,
    actor_user_id UUID NOT NULL,
    actor_role VARCHAR(32) NOT NULL,
    action VARCHAR(64) NOT NULL,
    target_type VARCHAR(64) NOT NULL,
    target_id VARCHAR(128) NOT NULL,
    details TEXT NULL,
    correlation_id VARCHAR(128) NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ops_audit_logs_created ON ops_audit_logs (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ops_audit_logs_target ON ops_audit_logs (target_type, target_id, created_at DESC);
