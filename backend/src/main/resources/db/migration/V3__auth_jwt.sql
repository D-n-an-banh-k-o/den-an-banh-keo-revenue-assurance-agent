-- Append-only Auth, JWT Rotation & Revocation tables on app_state.sqlite
-- Never touches sourceDataSource (revenue_assurance.sqlite mode=ro).

CREATE TABLE IF NOT EXISTS app_users (
    user_id        TEXT PRIMARY KEY,
    username       TEXT NOT NULL UNIQUE,
    password_hash  TEXT NOT NULL,
    display_name   TEXT NOT NULL,
    merchant_id    TEXT NOT NULL,
    role           TEXT NOT NULL,
    token_version  INTEGER NOT NULL DEFAULT 1,
    status         TEXT NOT NULL DEFAULT 'ACTIVE',
    created_at     TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS refresh_tokens (
    token_id       TEXT PRIMARY KEY,
    family_id      TEXT NOT NULL,
    user_id        TEXT NOT NULL,
    token_hash     TEXT NOT NULL UNIQUE,
    expires_at     TEXT NOT NULL,
    used_at        TEXT,
    replaced_by_id TEXT,
    revoked_at     TEXT,
    revoked_reason TEXT,
    created_at     TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS revoked_access_tokens (
    jti            TEXT PRIMARY KEY,
    user_id        TEXT NOT NULL,
    expires_at     TEXT NOT NULL,
    revoked_at     TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_refresh_family ON refresh_tokens (family_id);
CREATE INDEX IF NOT EXISTS idx_refresh_user ON refresh_tokens (user_id);
CREATE INDEX IF NOT EXISTS idx_revoked_expires ON revoked_access_tokens (expires_at);
