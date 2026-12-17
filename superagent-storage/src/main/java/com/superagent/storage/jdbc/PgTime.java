package com.superagent.storage.jdbc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;

/**
 * Instants in and out of {@code TIMESTAMPTZ} columns. The PostgreSQL driver refuses to read a {@code TIMESTAMPTZ} as a
 * {@code LocalDateTime}, so every store reads with {@link #instant} and writes with {@link #ts}; both are exact
 * whatever the JVM's or the session's time zone.
 */
final class PgTime {

    private PgTime() {
    }

    static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
