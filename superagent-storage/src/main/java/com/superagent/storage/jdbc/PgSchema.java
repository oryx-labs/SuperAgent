package com.superagent.storage.jdbc;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;

/**
 * The PostgreSQL schema: versioned SQL scripts applied by Flyway, in two sets.
 * <ul>
 *   <li><b>platform</b> ({@code classpath:db/migration/platform}): what spans companies (the companies themselves,
 *   the shared Worker registry, the price catalog).</li>
 *   <li><b>company</b> ({@code classpath:db/migration/company}): every company's data (users, agents, tasks, …), all
 *   in one database, each row carrying {@code company_id}; row-level security keeps them apart.</li>
 * </ul>
 * Each set keeps its own history table. The application and the tests build the schema the same way, through
 * {@link #migrateShared}.
 *
 * <p>Rules: a merged script is never edited (add {@code V{n}__…sql}); scripts only go forward; extensions a superuser
 * must create ({@code vector}) are installed by the database administrator, and scripts only say
 * {@code CREATE EXTENSION IF NOT EXISTS}, a no-op for them then.
 */
public final class PgSchema {

    private static final Logger log = LoggerFactory.getLogger(PgSchema.class);

    /** Run on every new connection: instants are stored as {@code TIMESTAMPTZ}, read and written in UTC. */
    public static final String SESSION_INIT = "SET TIME ZONE 'UTC'";

    public static final String PLATFORM = "classpath:db/migration/platform";
    public static final String COMPANY = "classpath:db/migration/company";

    private PgSchema() {
    }

    /** The database: platform tables and every company's tables. */
    public static void migrateShared(DataSource dataSource) {
        run(dataSource, PLATFORM, "flyway_platform_history");
        run(dataSource, COMPANY, "flyway_company_history");
    }

    /** Several instances starting together take turns: Flyway locks the history table while it migrates. */
    private static void run(DataSource dataSource, String location, String historyTable) {
        MigrateResult result = Flyway.configure()
                .dataSource(dataSource)
                .locations(location)
                .table(historyTable)
                // The two sets share the shared database: whichever runs second finds tables that aren't its own.
                // Starting its history at 0 still applies every script of its own from V1.
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .cleanDisabled(true)
                .load()
                .migrate();
        if (result.migrationsExecuted > 0) {
            log.info("{}: migrated to version {} ({} scripts)", historyTable, result.targetSchemaVersion,
                    result.migrationsExecuted);
        }
    }
}
