package com.superagent.storage.jdbc;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A migration runs as the application role with no company set, and the tenant policy binds that role too (FORCE ROW
 * LEVEL SECURITY): a migration that deletes rows across companies must lift that, or it deletes nothing and is still
 * recorded as done. Upgraded here: a database at the schema before the 42–47 scripts, with two companies' rows.
 */
class PgUpgradeWithDataTest {

    private static final String[] COMPANIES = {"old-a", "old-b"};

    @Test
    void anUpgradeDeletesAcrossCompaniesWhatItsScriptsSayTheyDelete() throws SQLException {
        String db = PgTestDb.empty("upgrade");
        migrate(db, PgSchema.PLATFORM, "flyway_platform_history", "8");
        migrate(db, PgSchema.COMPANY, "flyway_company_history", "41");
        for (String company : COMPANIES) {
            seed(db, company);
        }

        PgSchema.migrateShared(PgTestDb.dataSource(db));

        for (String company : COMPANIES) {
            inCompany(db, company, st -> {
                assertThat(ids(st, "SELECT id FROM channel_outbox ORDER BY id")).containsExactly("sent");
                assertThat(ids(st, "SELECT source_id FROM knowledge_source ORDER BY 1")).containsExactly("file-1");
                assertThat(ids(st, "SELECT id FROM knowledge_chunk ORDER BY 1")).containsExactly("file-chunk");
                assertThat(ids(st, "SELECT chunk_id FROM knowledge_embedding ORDER BY 1")).containsExactly("file-chunk");
                assertThat(ids(st, "SELECT setting_key FROM system_setting ORDER BY 1")).containsExactly("skill.seeded");
            });
        }
        inCompany(db, "old-a", st -> assertThat(ids(st, "SELECT relname FROM pg_class WHERE relname IN"
                + " ('channel_outbox', 'knowledge_source', 'knowledge_chunk', 'knowledge_embedding', 'system_setting')"
                + " AND NOT relforcerowsecurity")).as("tables still bound to their owner after the upgrade").isEmpty());
    }

    /** What the 41 schema holds for {@code company}: the rows the 42–47 scripts say they delete, and ones they keep. */
    private static void seed(String db, String company) throws SQLException {
        inCompany(db, company, st -> {
            for (String table : new String[] {"channel_outbox", "knowledge_source", "knowledge_chunk",
                    "knowledge_embedding", "system_setting", "org_pending_member"}) {
                st.execute(seedRow(company, table));
            }
        });
    }

    private static String seedRow(String c, String table) {
        switch (table) {
            case "channel_outbox":
                return "INSERT INTO channel_outbox (company_id, id, owner, channel, body, origin, approved,"
                        + " idempotency_key, status, attempts, next_at, created_at, updated_at) VALUES"
                        + " ('" + c + "', 'proposed', 'alice', 'feishu', 'waiting', 'agent', false, null, 'proposed', 0,"
                        + " now(), now(), now()),"
                        + " ('" + c + "', 'rejected', 'alice', 'feishu', 'turned down', 'agent', false, null,"
                        + " 'rejected', 0, now(), now(), now()),"
                        + " ('" + c + "', 'sent', 'alice', 'feishu', 'went out', 'agent', true, null, 'sent', 1,"
                        + " now(), now(), now())";
            case "knowledge_source":
                return "INSERT INTO knowledge_source (company_id, base_id, source_type, source_id, status, error,"
                        + " chunks, updated_at) VALUES ('" + c + "', 'kb', 'document', 'doc-1', 'indexed', null, 1,"
                        + " now()), ('" + c + "', 'kb', 'file', 'file-1', 'indexed', null, 1, now())";
            case "knowledge_chunk":
                return "INSERT INTO knowledge_chunk (company_id, id, base_id, source_type, source_id, seq, title,"
                        + " locator, text, owner, source_updated_at) VALUES"
                        + " ('" + c + "', 'doc-chunk', 'kb', 'document', 'doc-1', 1, null, null, 'synced', 'alice', now()),"
                        + " ('" + c + "', 'file-chunk', 'kb', 'file', 'file-1', 1, null, null, 'uploaded', 'alice', now())";
            case "knowledge_embedding":
                return "INSERT INTO knowledge_embedding (company_id, chunk_id, model, dim, embedding, updated_at)"
                        + " VALUES ('" + c + "', 'doc-chunk', 'm', 3, '[1,2,3]', now()),"
                        + " ('" + c + "', 'file-chunk', 'm', 3, '[1,2,3]', now())";
            case "system_setting":
                return "INSERT INTO system_setting (company_id, setting_key, setting_value, updated_at) VALUES"
                        + " ('" + c + "', 'knowledge.doc-sync', '{}', now()),"
                        + " ('" + c + "', 'knowledge.vision', 'true', now()),"
                        + " ('" + c + "', 'skill.seeded', 'true', now())";
            default:
                return "INSERT INTO org_pending_member (company_id, id, provider, external_id, name, added_at,"
                        + " updated_at) VALUES ('" + c + "', 'pending-1', 'feishu', 'ext-1', 'Someone', now(), now())";
        }
    }

    private static void migrate(String db, String location, String history, String target) {
        Flyway.configure()
                .dataSource(PgTestDb.dataSource(db))
                .locations(location)
                .table(history)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target(target)
                .load()
                .migrate();
    }

    /** One connection of the application role, set to {@code company} for its whole use, as the application's is. */
    private static void inCompany(String db, String company, WithStatement work) throws SQLException {
        try (Connection c = PgTestDb.dataSource(db).getConnection(); Statement st = c.createStatement()) {
            st.execute("SELECT set_config('app.company_id', '" + company + "', false)");
            work.run(st);
        }
    }

    @FunctionalInterface
    private interface WithStatement {
        void run(Statement st) throws SQLException;
    }

    private static List<String> ids(Statement st, String query) throws SQLException {
        List<String> found = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(query)) {
            while (rs.next()) {
                found.add(rs.getString(1));
            }
        }
        return found;
    }
}
