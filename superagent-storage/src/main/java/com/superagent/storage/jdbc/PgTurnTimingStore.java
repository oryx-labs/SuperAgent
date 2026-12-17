package com.superagent.storage.jdbc;

import com.superagent.core.timing.TurnTiming;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

/** PostgreSQL turn timings: schema in Flyway, upsert on the message id. */
public class PgTurnTimingStore extends AbstractJdbcTurnTimingStore {

    public PgTurnTimingStore(JdbcTemplate jdbc) {
        super(jdbc);
    }

    @Override
    protected String readFinal() {
        return "";
    }

    @Override
    protected Object timeParam(Instant instant) {
        return PgTime.ts(instant);
    }

    @Override
    protected Instant readTime(ResultSet rs, String column) throws SQLException {
        return PgTime.instant(rs, column);
    }

    @Override
    public void save(TurnTiming t) {
        jdbc.update("INSERT INTO turn_timing " + INSERT + " ON CONFLICT (company_id, message_id) DO UPDATE SET"
                + " session_id = EXCLUDED.session_id, label = EXCLUDED.label, started_at = EXCLUDED.started_at,"
                + " finished_at = EXCLUDED.finished_at, prep_ms = EXCLUDED.prep_ms, startup_ms = EXCLUDED.startup_ms,"
                + " model_ms = EXCLUDED.model_ms, tools_ms = EXCLUDED.tools_ms, output_ms = EXCLUDED.output_ms,"
                + " retry_ms = EXCLUDED.retry_ms, save_ms = EXCLUDED.save_ms, attempts = EXCLUDED.attempts,"
                + " tools = EXCLUDED.tools, dispatch_ms = EXCLUDED.dispatch_ms", params(t));
    }
}
