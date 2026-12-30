-- Authentication (users, login identities, rotating refresh tokens) and the analysis columns the
-- per-user features build on. Deviations from the auth spec's "V2__auth.sql":
--   * file is V3 (V2 is algorithm_type_hint);
--   * also adds analysis.client_id (anonymous client cookie id), which the spec assumes exists.
-- gen_random_uuid() is built into PostgreSQL 13+ (docker-compose and Testcontainers use 16), so no
-- pgcrypto extension is needed.

CREATE TABLE users (
  id             BIGSERIAL PRIMARY KEY,
  email          VARCHAR(255) NOT NULL UNIQUE,   -- stored lowercased
  name           VARCHAR(100),
  avatar_url     TEXT,
  created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_login_at  TIMESTAMPTZ
);

CREATE TABLE auth_identity (
  id                BIGSERIAL PRIMARY KEY,
  user_id           BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  provider          VARCHAR(20) NOT NULL,        -- GOOGLE / EMAIL
  provider_user_id  VARCHAR(255) NOT NULL,       -- Google "sub", or the email
  created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (provider, provider_user_id)
);

CREATE TABLE refresh_token (
  id           BIGSERIAL PRIMARY KEY,
  user_id      BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  family_id    UUID NOT NULL,                    -- all rotations of one login session
  token_hash   CHAR(64) NOT NULL UNIQUE,         -- SHA-256 hex, never the raw token
  expires_at   TIMESTAMPTZ NOT NULL,
  revoked_at   TIMESTAMPTZ,
  replaced_by  BIGINT REFERENCES refresh_token(id),
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_refresh_user ON refresh_token(user_id);
CREATE INDEX idx_refresh_family ON refresh_token(family_id);
CREATE INDEX idx_refresh_expires ON refresh_token(expires_at);

ALTER TABLE analysis ADD COLUMN user_id   BIGINT REFERENCES users(id);   -- null = anonymous
ALTER TABLE analysis ADD COLUMN client_id VARCHAR(64);                    -- anonymous client cookie id
ALTER TABLE analysis ADD COLUMN public_id UUID NOT NULL DEFAULT gen_random_uuid();
CREATE UNIQUE INDEX idx_analysis_public_id ON analysis(public_id);
CREATE INDEX idx_analysis_user ON analysis(user_id, created_at DESC);
