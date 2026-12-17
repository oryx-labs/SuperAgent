package com.superagent.storage.jdbc;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

/** The agent run log on PostgreSQL (table made by Flyway); retention is a plain DELETE. */
public class PgAgentLogStore extends AbstractJdbcAgentLogStore {

    public PgAgentLogStore(JdbcTemplate jdbc) {
        super(jdbc);
    }

    @Override
    protected void deleteWhere(String where, Object... args) {
        jdbc.update("DELETE FROM agent_log WHERE " + where, args);
    }

    @Override
    protected Object timeParam(Instant instant) {
        return PgTime.ts(instant);
    }

    @Override
    protected Instant readTime(ResultSet rs, String column) throws SQLException {
        return PgTime.instant(rs, column);
    }
}
