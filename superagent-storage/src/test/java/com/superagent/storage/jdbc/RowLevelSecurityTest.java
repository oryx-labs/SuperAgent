package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Row-level security as the database-side backstop: a query that forgets {@code company_id} still sees only the
 * company its connection is scoped to, and with no company it sees nothing.
 */
@ExtendWith(InCompany.class)
class RowLevelSecurityTest {

    /**
     * Platform tables that happen to carry a company_id ({@code worker}, {@code worker_registration_token}), the three
     * looked up before their company is known — sign-in by phone, an invite link, a Worker's personal token — and the
     * three platform ones whose own row names the company, so they are read signed out: an inbound alert token
     * ({@code platform/V2}), an OAuth handshake state ({@code platform/V5}) and an open API token found by its hash
     * ({@code platform/V7}). {@code company/V2}'s loop protects the latter three on a fresh database; {@code
     * company/V39} takes it back off, matching an upgraded database where they were added after V2 had run.
     */
    private static final Set<String> UNPROTECTED = Set.of("worker", "worker_registration_token", "app_user",
            "invitation", "personal_worker_token", "notification_inbound_token", "oauth_state", "api_access_token");

    @Test
    void aQueryWithoutACompanyConditionStillSeesOnlyItsOwnCompany() {
        JdbcTemplate jdbc = PgTestDb.fresh("rls");
        TenantContext.run(InCompany.ID, () -> item(jdbc, "i1", "p1"));
        TenantContext.run(InCompany.OTHER, () -> item(jdbc, "i2", "p2"));

        // No company condition at all: the policy adds it.
        assertThat(TenantContext.call(InCompany.ID, () -> items(jdbc))).containsExactly("i1");
        assertThat(TenantContext.call(InCompany.OTHER, () -> items(jdbc))).containsExactly("i2");
        TenantContext.clear();
        assertThat(items(jdbc)).as("no company, no rows").isEmpty();
    }

    @Test
    void aRowOfAnotherCompanyCannotBeWritten() {
        JdbcTemplate jdbc = PgTestDb.fresh("rls-write");
        TenantContext.run(InCompany.ID, () -> {
            assertThatThrownBy(() -> jdbc.update("INSERT INTO project_item (company_id, kind, item_id, project_id, updated_at)"
                            + " VALUES (?, 'TASK', 'x', 'p9', ?)", InCompany.OTHER, PgTime.ts(Instant.now())))
                    .as("a row for another company is refused")
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        });
        TenantContext.run(InCompany.OTHER, () -> {
            item(jdbc, "i2", "p2");
            TenantContext.run(InCompany.ID, () -> assertThat(jdbc.update(
                    "UPDATE project_item SET project_id = 'p9' WHERE item_id = 'i2'"))
                    .as("another company's row is out of reach").isZero());
        });
    }

    @Test
    void everyCompanyTableIsProtectedExceptTheDocumentedLookups() {
        JdbcTemplate jdbc = PgTestDb.fresh("rls-policies");
        List<String> protectedTables = jdbc.queryForList("SELECT c.relname FROM pg_class c"
                + " JOIN pg_namespace n ON n.oid = c.relnamespace"
                + " WHERE n.nspname = current_schema() AND c.relkind = 'r' AND c.relrowsecurity", String.class);
        Set<String> withPolicy = new TreeSet<>(jdbc.queryForList("SELECT DISTINCT tablename FROM pg_policies"
                + " WHERE schemaname = current_schema() AND policyname = 'tenant'", String.class));
        Set<String> companyTables = new TreeSet<>(jdbc.queryForList("SELECT table_name FROM information_schema.columns"
                + " WHERE table_schema = current_schema() AND column_name = 'company_id'", String.class));

        assertThat(new TreeSet<>(protectedTables)).containsExactlyInAnyOrderElementsOf(withPolicy);
        assertThat(withPolicy).containsExactlyInAnyOrderElementsOf(
                companyTables.stream().filter(t -> !UNPROTECTED.contains(t)).toList());
        // Every policy asks the connection's company, and applies to writes as well as reads.
        Integer wrong = jdbc.queryForObject("SELECT COUNT(*) FROM pg_policies WHERE schemaname = current_schema()"
                + " AND (qual NOT LIKE '%current_setting%' OR with_check NOT LIKE '%current_setting%')", Integer.class);
        assertThat(wrong).isZero();
    }

    @Test
    void aConnectionIsScopedToTheCompanyItIsBorrowedFor() throws Exception {
        JdbcTemplate jdbc = PgTestDb.fresh("rls-scope");
        TenantContext.run(InCompany.ID, () -> {
            try (var c = jdbc.getDataSource().getConnection()) {
                assertThat(TenantDataSource.companyOf(c)).contains(InCompany.ID);
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        TenantContext.clear();
        try (var c = jdbc.getDataSource().getConnection()) {
            assertThat(TenantDataSource.companyOf(c)).isEmpty();
        }
    }

    private static void item(JdbcTemplate jdbc, String itemId, String projectId) {
        jdbc.update("INSERT INTO project_item (company_id, kind, item_id, project_id, updated_at) VALUES (?, 'TASK', ?, ?, ?)",
                TenantSchema.company(), itemId, projectId, PgTime.ts(Instant.now()));
    }

    private static List<String> items(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT item_id FROM project_item ORDER BY item_id", String.class);
    }
}
