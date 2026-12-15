package com.superagent.storage.jdbc;

import org.springframework.jdbc.core.JdbcTemplate;

/** MySQL detail tables for the observability module. Each one self-creates on first use. */
public class MysqlObservabilityStore extends AbstractJdbcObservabilityStore {

    private static final String QUALITY_ROLLUP_DDL = """
                CREATE TABLE IF NOT EXISTS obs_quality_rollup (
                  company_id  VARCHAR(64) NOT NULL,
                  bucket_start DATETIME(3) NOT NULL,
                  bucket      VARCHAR(8)  NOT NULL,
                  flow        VARCHAR(40) NOT NULL DEFAULT '',
                  model       VARCHAR(100) NOT NULL DEFAULT '',
                  signal_type VARCHAR(32) NOT NULL,
                  count       INT         NOT NULL DEFAULT 0,
                  sum_value   DOUBLE      NOT NULL DEFAULT 0,
                  PRIMARY KEY (company_id, bucket, bucket_start, flow, model, signal_type)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """;

    public MysqlObservabilityStore(JdbcTemplate jdbc) {
        super(jdbc);
        create("""
                CREATE TABLE IF NOT EXISTS obs_trace (
                  company_id VARCHAR(64)  NOT NULL,
                  id         VARCHAR(128) NOT NULL,
                  kind       VARCHAR(16)  NOT NULL,
                  subject_id VARCHAR(64),
                  user_id    VARCHAR(64),
                  agent_id   VARCHAR(64),
                  project_id VARCHAR(64),
                  started_at DATETIME(3)  NOT NULL,
                  ended_at   DATETIME(3),
                  status     VARCHAR(16)  NOT NULL,
                  summary    TEXT,
                  flow       VARCHAR(40),
                  model      VARCHAR(100),
                  duration_ms BIGINT,
                  PRIMARY KEY (company_id, id),
                  KEY idx_obs_trace_subject (company_id, subject_id, started_at),
                  KEY idx_obs_trace_time (company_id, started_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS obs_span (
                  company_id         VARCHAR(64)  NOT NULL,
                  id                 VARCHAR(64)  NOT NULL,
                  trace_id           VARCHAR(128) NOT NULL,
                  parent_span_id     VARCHAR(64),
                  kind               VARCHAR(24)  NOT NULL,
                  name               VARCHAR(160) NOT NULL,
                  step               VARCHAR(64),
                  attempt            INT          NOT NULL DEFAULT 1,
                  started_at         DATETIME(3)  NOT NULL,
                  ended_at           DATETIME(3),
                  status             VARCHAR(16)  NOT NULL,
                  error_code         VARCHAR(64),
                  model              VARCHAR(100),
                  provider           VARCHAR(40),
                  tokens_in          BIGINT,
                  tokens_out         BIGINT,
                  tokens_cache_read  BIGINT,
                  tokens_cache_write BIGINT,
                  cost_usd           DECIMAL(12,6),
                  attributes         TEXT,
                  sample_rate        DOUBLE       NOT NULL DEFAULT 1,
                  duration_ms        BIGINT,
                  PRIMARY KEY (company_id, id),
                  KEY idx_obs_span_trace (company_id, trace_id, started_at),
                  KEY idx_obs_span_kind (company_id, kind, started_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS obs_model_call (
                  company_id         VARCHAR(64)  NOT NULL,
                  id                 VARCHAR(64)  NOT NULL,
                  trace_id           VARCHAR(128) NOT NULL,
                  span_id            VARCHAR(64),
                  model              VARCHAR(100) NOT NULL,
                  provider           VARCHAR(40)  NOT NULL,
                  price_snapshot     TEXT,
                  tokens_in          BIGINT       NOT NULL DEFAULT 0,
                  tokens_out         BIGINT       NOT NULL DEFAULT 0,
                  tokens_cache_read  BIGINT       NOT NULL DEFAULT 0,
                  tokens_cache_write BIGINT       NOT NULL DEFAULT 0,
                  cost_usd           DECIMAL(12,6) NOT NULL DEFAULT 0,
                  ttft_ms            INT,
                  total_ms           INT,
                  status             VARCHAR(16)  NOT NULL,
                  error_code         VARCHAR(64),
                  created_at         DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id),
                  KEY idx_obs_call_trace (company_id, trace_id),
                  KEY idx_obs_call_model (company_id, model, created_at),
                  KEY idx_obs_call_time (company_id, created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS obs_slo (
                  company_id          VARCHAR(64) NOT NULL PRIMARY KEY,
                  name                VARCHAR(100) NOT NULL,
                  window_days         INT NOT NULL DEFAULT 7,
                  target_success_rate DOUBLE NOT NULL DEFAULT 0.95,
                  p95_budget_ms       BIGINT NOT NULL DEFAULT 30000,
                  enabled             TINYINT(1) NOT NULL DEFAULT 1,
                  updated_at          DATETIME(3) NOT NULL
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS obs_cost_rollup (
                  company_id   VARCHAR(64)   NOT NULL,
                  bucket_start DATETIME(3)   NOT NULL,
                  bucket       VARCHAR(8)    NOT NULL,
                  rollup_key   VARCHAR(100)  NOT NULL,
                  calls        INT           NOT NULL DEFAULT 0,
                  cost_usd     DECIMAL(12,6) NOT NULL DEFAULT 0,
                  tokens_in    BIGINT        NOT NULL DEFAULT 0,
                  tokens_out   BIGINT        NOT NULL DEFAULT 0,
                  PRIMARY KEY (company_id, bucket, bucket_start, rollup_key)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS obs_latency_rollup (
                  company_id   VARCHAR(64) NOT NULL,
                  bucket_start DATETIME(3) NOT NULL,
                  bucket       VARCHAR(8)  NOT NULL,
                  segment      VARCHAR(32) NOT NULL,
                  count        INT         NOT NULL DEFAULT 0,
                  p50_ms       BIGINT      NOT NULL DEFAULT 0,
                  p95_ms       BIGINT      NOT NULL DEFAULT 0,
                  p99_ms       BIGINT      NOT NULL DEFAULT 0,
                  PRIMARY KEY (company_id, bucket, bucket_start, segment)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create(QUALITY_ROLLUP_DDL);
        create("""
                CREATE TABLE IF NOT EXISTS obs_quality_signal (
                  company_id   VARCHAR(64)  NOT NULL,
                  id           VARCHAR(64)  NOT NULL,
                  trace_id     VARCHAR(128) NOT NULL,
                  task_id      VARCHAR(64),
                  type         VARCHAR(32)  NOT NULL,
                  signal_value DOUBLE       NOT NULL DEFAULT 0,
                  source       VARCHAR(32)  NOT NULL,
                  confidence   DOUBLE,
                  created_at   DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id),
                  KEY idx_obs_quality_trace (company_id, trace_id),
                  KEY idx_obs_quality_type (company_id, type, created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        migrate();
    }

    /**
     * Tables made before the columns the aggregates need: add them, and work out the durations of the rows already
     * there once. The quality rollups gained work type and model in their key; they are derived, so the old table is
     * dropped and refilled by the next rollup run.
     */
    private void migrate() {
        if (!TenantSchema.hasColumn(jdbc, "obs_trace", "duration_ms")) {
            jdbc.execute("ALTER TABLE obs_trace ADD COLUMN flow VARCHAR(40), ADD COLUMN model VARCHAR(100), "
                    + "ADD COLUMN duration_ms BIGINT");
            jdbc.update("UPDATE obs_trace SET duration_ms = TIMESTAMPDIFF(MICROSECOND, started_at, ended_at) DIV 1000 "
                    + "WHERE ended_at IS NOT NULL");
        }
        if (!TenantSchema.hasColumn(jdbc, "obs_span", "duration_ms")) {
            jdbc.execute("ALTER TABLE obs_span ADD COLUMN duration_ms BIGINT");
            jdbc.update("UPDATE obs_span SET duration_ms = TIMESTAMPDIFF(MICROSECOND, started_at, ended_at) DIV 1000 "
                    + "WHERE ended_at IS NOT NULL");
        }
        if (!TenantSchema.hasColumn(jdbc, "obs_quality_rollup", "flow")) {
            jdbc.execute("DROP TABLE obs_quality_rollup");
            create(QUALITY_ROLLUP_DDL);
        }
    }
}
