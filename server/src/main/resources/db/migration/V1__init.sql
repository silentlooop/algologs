-- Initial schema. Deviations from the spec:
--   * measured_* columns are VARCHAR(100) (not 30): the classifier's
--     "≥ O(n³) or exponential (too slow to measure further)" result is 52 chars.
--   * retry_count supports stuck-job recovery's "max 2 retries, then FAILED" rule.

CREATE TABLE analysis (
  id                BIGSERIAL PRIMARY KEY,
  code              TEXT        NOT NULL,
  code_hash         CHAR(64)    NOT NULL,
  class_name        VARCHAR(100),
  parameter_types   VARCHAR(500),
  status            VARCHAR(20) NOT NULL,      -- QUEUED / RUNNING / DONE / FAILED
  error_code        VARCHAR(40),
  error_message     TEXT,
  measured_best     VARCHAR(100),
  measured_average  VARCHAR(100),
  measured_worst    VARCHAR(100),
  measured_space    VARCHAR(100),
  confidence        DOUBLE PRECISION,
  uncertain         BOOLEAN     DEFAULT FALSE,
  llm_insight       JSONB,                     -- full LlmInsight, null if unavailable
  verified          BOOLEAN,
  speedup_factor    DOUBLE PRECISION,
  speedup_at_n      INT,
  client_ip         VARCHAR(45),
  retry_count       INT         NOT NULL DEFAULT 0,
  created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
  started_at        TIMESTAMPTZ,
  finished_at       TIMESTAMPTZ
);

CREATE INDEX idx_analysis_status  ON analysis(status);
CREATE INDEX idx_analysis_hash    ON analysis(code_hash);

CREATE TABLE measurement (
  id            BIGSERIAL PRIMARY KEY,
  analysis_id   BIGINT       NOT NULL REFERENCES analysis(id) ON DELETE CASCADE,
  shape         VARCHAR(10)  NOT NULL,   -- SORTED / RANDOM / REVERSED
  n             INT          NOT NULL,
  time_ms       DOUBLE PRECISION NOT NULL,
  memory_bytes  BIGINT       NOT NULL
);

CREATE INDEX idx_measurement_analysis ON measurement(analysis_id);
