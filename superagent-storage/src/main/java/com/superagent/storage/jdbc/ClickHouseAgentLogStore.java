package com.superagent.storage.jdbc;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/** ClickHouse agent run-log store: self-creating append-only {@code MergeTree}; retention via {@code ALTER ... DELETE}. */
public class ClickHouseAgentLogStore extends AbstractJdbcAgentLogStore {

    private static final List<String> SCHEMA = List.of(
            """
            CREATE TABLE IF NOT EXISTS agent_log (
              company_id String,
              id       String,
              agent_id String,
              owner    String,
              at_time  DateTime64(3, 'UTC'),
              level    String,
              category String,
              summary  String,
              detail   String
            ) ENGINE = MergeTree
            ORDER BY (company_id, agent_id, at_time)
            """);

    public ClickHouseAgentLogStore(JdbcTemplate jdbc) {
        super(jdbc);
        SCHEMA.forEach(jdbc::execute);
    }

    @Override
    protected Object timeParam(java.time.Instant instant) {
        return instant == null ? null : java.time.LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    @Override
    protected java.time.Instant readTime(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        java.time.LocalDateTime ldt = rs.getObject(column, java.time.LocalDateTime.class);
        return ldt == null ? null : ldt.toInstant(java.time.ZoneOffset.UTC);
    }

    @Override
    protected void deleteWhere(String where, Object... args) {
        jdbc.update("ALTER TABLE agent_log DELETE WHERE " + where, args);
    }
}
