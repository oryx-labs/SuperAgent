package com.superagent.storage.jdbc;

import com.superagent.core.timing.TurnTiming;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

/** ClickHouse turn timings: {@code ReplacingMergeTree(finished_at)}; writes are inserts, reads use FINAL. */
public class ClickHouseTurnTimingStore extends AbstractJdbcTurnTimingStore {

    public ClickHouseTurnTimingStore(JdbcTemplate jdbc) {
        super(jdbc);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS turn_timing (
                  company_id String, message_id String, session_id String, label String,
                  started_at DateTime64(3, 'UTC'), finished_at DateTime64(3, 'UTC'),
                  prep_ms Int64, startup_ms Int64, model_ms Int64, tools_ms Int64, output_ms Int64, retry_ms Int64,
                  save_ms Int64, attempts Int32, tools String, dispatch_ms Int64 DEFAULT 0
                ) ENGINE = ReplacingMergeTree(finished_at)
                ORDER BY (company_id, message_id)
                """);
        jdbc.execute("ALTER TABLE turn_timing ADD COLUMN IF NOT EXISTS dispatch_ms Int64 DEFAULT 0");
    }

    @Override
    protected String readFinal() {
        return " FINAL";
    }

    @Override
    protected Object timeParam(Instant instant) {
        return instant == null ? null : java.time.LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    @Override
    protected Instant readTime(ResultSet rs, String column) throws SQLException {
        java.time.LocalDateTime t = rs.getObject(column, java.time.LocalDateTime.class);
        return t == null ? null : t.toInstant(java.time.ZoneOffset.UTC);
    }

    @Override
    public void save(TurnTiming t) {
        jdbc.update("INSERT INTO turn_timing " + INSERT, params(t));
    }
}
