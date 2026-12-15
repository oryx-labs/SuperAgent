package com.superagent.storage.jdbc;

import org.springframework.jdbc.core.JdbcTemplate;

/** MySQL tables for unified notifications. Each one self-creates on first use. */
public class MysqlNotifyStore extends AbstractJdbcNotifyStore {

    public MysqlNotifyStore(JdbcTemplate jdbc) {
        super(jdbc);
        create("""
                CREATE TABLE IF NOT EXISTS notification (
                  company_id   VARCHAR(64)   NOT NULL,
                  id           VARCHAR(64)   NOT NULL,
                  kind         VARCHAR(16)   NOT NULL,
                  source       VARCHAR(64)   NOT NULL,
                  severity     VARCHAR(16)   NOT NULL,
                  title        VARCHAR(500)  NOT NULL,
                  body         TEXT,
                  link         VARCHAR(1000),
                  labels       TEXT,
                  fingerprint  VARCHAR(190),
                  status       VARCHAR(16)   NOT NULL,
                  recipient    VARCHAR(128),
                  inapp        BOOLEAN       NOT NULL DEFAULT TRUE,
                  alert_count  INT           NOT NULL DEFAULT 1,
                  first_at     DATETIME(3)   NOT NULL,
                  last_at      DATETIME(3)   NOT NULL,
                  resolved_at  DATETIME(3),
                  PRIMARY KEY (company_id, id),
                  KEY idx_notification_fp (company_id, fingerprint, status),
                  KEY idx_notification_list (company_id, status, last_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS notification_delivery (
                  company_id      VARCHAR(64)  NOT NULL,
                  id              VARCHAR(64)  NOT NULL,
                  notification_id VARCHAR(64)  NOT NULL,
                  channel_id      VARCHAR(64)  NOT NULL,
                  target          VARCHAR(255) NOT NULL DEFAULT '',
                  state           VARCHAR(16)  NOT NULL,
                  attempts        INT          NOT NULL DEFAULT 0,
                  next_at         DATETIME(3)  NOT NULL,
                  error           TEXT,
                  sent_at         DATETIME(3),
                  ack_at          DATETIME(3),
                  created_at      DATETIME(3)  NOT NULL,
                  lease_until     DATETIME(3),
                  group_key       VARCHAR(190),
                  PRIMARY KEY (company_id, id),
                  UNIQUE KEY uk_delivery (company_id, notification_id, channel_id, target),
                  KEY idx_delivery_due (company_id, state, next_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        if (!TenantSchema.hasColumn(jdbc, "notification_delivery", "lease_until")) {
            jdbc.execute("ALTER TABLE notification_delivery ADD COLUMN lease_until DATETIME(3)");
        }
        if (!TenantSchema.hasColumn(jdbc, "notification_delivery", "group_key")) {
            jdbc.execute("ALTER TABLE notification_delivery ADD COLUMN group_key VARCHAR(190)");
        }
        create("""
                CREATE TABLE IF NOT EXISTS notification_channel (
                  company_id            VARCHAR(64)  NOT NULL,
                  id                    VARCHAR(64)  NOT NULL,
                  type                  VARCHAR(16)  NOT NULL,
                  name                  VARCHAR(200) NOT NULL,
                  target                VARCHAR(1000),
                  enabled               BOOLEAN      NOT NULL DEFAULT TRUE,
                  config_cipher         TEXT,
                  min_severity          VARCHAR(16)  NOT NULL DEFAULT 'INFO',
                  consecutive_failures  INT          NOT NULL DEFAULT 0,
                  last_success_at       DATETIME(3),
                  last_error            TEXT,
                  created_at            DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS notification_route (
                  company_id     VARCHAR(64)  NOT NULL,
                  id             VARCHAR(64)  NOT NULL,
                  name           VARCHAR(200) NOT NULL,
                  match_kind     VARCHAR(16),
                  match_source   VARCHAR(64),
                  min_severity   VARCHAR(16)  NOT NULL DEFAULT 'INFO',
                  labels         TEXT,
                  enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
                  channel_ids    TEXT,
                  repeat_minutes INT          NOT NULL DEFAULT 0,
                  group_minutes  INT          NOT NULL DEFAULT 0,
                  created_at     DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        if (!TenantSchema.hasColumn(jdbc, "notification_route", "group_minutes")) {
            jdbc.execute("ALTER TABLE notification_route ADD COLUMN group_minutes INT NOT NULL DEFAULT 0");
        }
        create("""
                CREATE TABLE IF NOT EXISTS notification_silence (
                  company_id VARCHAR(64)   NOT NULL,
                  id         VARCHAR(64)   NOT NULL,
                  source     VARCHAR(64),
                  labels     TEXT,
                  starts_at  DATETIME(3)   NOT NULL,
                  ends_at    DATETIME(3)   NOT NULL,
                  reason     VARCHAR(500),
                  created_by VARCHAR(128),
                  created_at DATETIME(3)   NOT NULL,
                  PRIMARY KEY (company_id, id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        create("""
                CREATE TABLE IF NOT EXISTS notification_detector (
                  company_id       VARCHAR(64)  NOT NULL,
                  detector_key     VARCHAR(64)  NOT NULL,
                  enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
                  threshold_json   TEXT,
                  interval_seconds INT          NOT NULL DEFAULT 60,
                  last_run_at      DATETIME(3),
                  last_reading     VARCHAR(500),
                  PRIMARY KEY (company_id, detector_key)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }
}
