-- Append-only operational extensions for MS4-01 (5 Security Controls)
-- Note: V1 triggers trg_audit_logs_no_update and trg_audit_logs_no_delete remain strictly enforced.

ALTER TABLE approval_requests ADD COLUMN order_id TEXT;
ALTER TABLE approval_requests ADD COLUMN note TEXT;
CREATE INDEX IF NOT EXISTS idx_approval_merchant_order ON approval_requests (merchant_id, order_id);

ALTER TABLE audit_logs ADD COLUMN actor_1 TEXT;
ALTER TABLE audit_logs ADD COLUMN actor_2 TEXT;
ALTER TABLE audit_logs ADD COLUMN action TEXT;
ALTER TABLE audit_logs ADD COLUMN status_after TEXT;
ALTER TABLE audit_logs ADD COLUMN evidence_summary TEXT;
ALTER TABLE audit_logs ADD COLUMN control_note TEXT;
ALTER TABLE audit_logs ADD COLUMN raw_json TEXT;
CREATE INDEX IF NOT EXISTS idx_audit_merchant_created ON audit_logs (merchant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_consent_merchant_at ON merchant_consents (merchant_id, consented_at);
