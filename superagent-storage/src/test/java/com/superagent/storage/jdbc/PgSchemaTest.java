package com.superagent.storage.jdbc;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** The Flyway baseline applies to an empty database, sessions run in UTC, and test databases are separate. */
class PgSchemaTest {

    @Test
    void aFreshDatabaseHasTheMigratedSchemaInUtc() {
        JdbcTemplate a = PgTestDb.fresh("schema-a");
        JdbcTemplate b = PgTestDb.fresh("schema-b");

        assertThat(a.queryForObject("SELECT COUNT(*) FROM flyway_company_history WHERE success", Integer.class))
                .isPositive();
        assertThat(a.queryForObject("SHOW TIME ZONE", String.class)).isEqualTo("UTC");
        assertThat(a.queryForObject("SELECT current_database()", String.class))
                .isNotEqualTo(b.queryForObject("SELECT current_database()", String.class));

        a.execute("CREATE TABLE probe (id TEXT PRIMARY KEY)");
        a.update("INSERT INTO probe VALUES ('x')");
        assertThat(b.queryForObject("SELECT COUNT(*) FROM pg_tables WHERE tablename = 'probe'", Integer.class)).isZero();
    }
}
