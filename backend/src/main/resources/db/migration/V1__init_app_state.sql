-- Append-only initialization schema for app_state.sqlite (MS2-05 / Goal 6.4)
CREATE TABLE IF NOT EXISTS reconciliation_cases (
    case_id TEXT PRIMARY KEY,
    merchant_id TEXT NOT NULL,
    entity_type TEXT NOT NULL,
    order_id TEXT,
    statement_line_id TEXT,
    root_cause_code TEXT NOT NULL,
    priority_tier TEXT NOT NULL,
    bucket_color TEXT NOT NULL,
    is_exception INTEGER NOT NULL,
    contractual_net_vnd INTEGER,
    actual_settled_vnd INTEGER NOT NULL DEFAULT 0,
    expected_payout_date TEXT,
    open_exposure_vnd INTEGER NOT NULL DEFAULT 0,
    rail_assumed_domestic INTEGER NOT NULL DEFAULT 0,
    default_owner TEXT,
    evidence_json TEXT NOT NULL,
    computed_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_recon_merchant ON reconciliation_cases (merchant_id, priority_tier);
CREATE INDEX IF NOT EXISTS idx_recon_order ON reconciliation_cases (order_id);

CREATE TABLE IF NOT EXISTS approval_requests (
    request_id TEXT PRIMARY KEY,
    case_id TEXT NOT NULL,
    merchant_id TEXT NOT NULL,
    action_type TEXT NOT NULL,
    amount_vnd INTEGER NOT NULL,
    changes_books INTEGER NOT NULL,
    requires_dual_approval INTEGER NOT NULL,
    status TEXT NOT NULL,
    approver_1 TEXT,
    approver_2 TEXT,
    draft_payload_json TEXT NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS audit_logs (
    log_id TEXT PRIMARY KEY,
    merchant_id TEXT NOT NULL,
    request_id TEXT,
    order_id TEXT,
    actor TEXT NOT NULL,
    event_type TEXT NOT NULL,
    source_records_json TEXT NOT NULL,
    detail_masked TEXT NOT NULL,
    created_at TEXT NOT NULL
);

-- Enforce immutable append-only audit_logs at DB level (Mục 6.4 / RULE-02)
CREATE TRIGGER IF NOT EXISTS trg_audit_logs_no_update
BEFORE UPDATE ON audit_logs
BEGIN
    SELECT RAISE(ABORT, 'audit_logs is immutable (UPDATE forbidden)');
END;

CREATE TRIGGER IF NOT EXISTS trg_audit_logs_no_delete
BEFORE DELETE ON audit_logs
BEGIN
    SELECT RAISE(ABORT, 'audit_logs is immutable (DELETE forbidden)');
END;

CREATE TABLE IF NOT EXISTS merchant_consents (
    consent_id TEXT PRIMARY KEY,
    merchant_id TEXT NOT NULL,
    consent_granted INTEGER NOT NULL,
    consented_by TEXT NOT NULL,
    purpose TEXT NOT NULL,
    consented_at TEXT NOT NULL
);
