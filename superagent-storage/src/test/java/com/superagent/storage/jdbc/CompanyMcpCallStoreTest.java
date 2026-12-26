package com.superagent.storage.jdbc;

import com.superagent.core.companymcp.CompanyMcpCall;
import com.superagent.core.companymcp.CompanyMcpCallPage;
import com.superagent.core.companymcp.CompanyMcpCallQuery;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** The company MCP call log on PostgreSQL: newest first, paged, narrowed by filters and a time window. */
@ExtendWith(InCompany.class)
class CompanyMcpCallStoreTest {

    private static CompanyMcpCall call(String id, String tool, String status, Instant at) {
        return new CompanyMcpCall(id, "s1", "o1", tool, "alice", null, "chat", true, null, status, 200, 12, null, at,
                null);
    }

    @Test
    void aPageIsNewestFirstAndNarrowedByTheTimeWindowAndFilters() {
        JdbcTemplate jdbc = PgTestDb.fresh("company-mcp-call");
        PgCompanyMcpCallStore store = new PgCompanyMcpCallStore(jdbc);
        Instant now = Instant.now();
        store.append(call("c1", "ticket_get", CompanyMcpCall.STATUS_OK, now.minusSeconds(30)));
        store.append(call("c2", "ticket_get", CompanyMcpCall.STATUS_ERROR, now.minusSeconds(20)));
        store.append(call("c3", "ticket_list", CompanyMcpCall.STATUS_OK, now.minusSeconds(10)));

        CompanyMcpCallPage first = store.query(new CompanyMcpCallQuery(null, null, null, null, null, null, 1, 2));
        assertThat(first.total()).isEqualTo(3);
        assertThat(first.items()).extracting(CompanyMcpCall::id).containsExactly("c3", "c2");
        CompanyMcpCallPage second = store.query(new CompanyMcpCallQuery(null, null, null, null, null, null, 2, 2));
        assertThat(second.items()).extracting(CompanyMcpCall::id).containsExactly("c1");

        assertThat(store.query(new CompanyMcpCallQuery(null, "ticket_get", null, null, null, null, 1, 20)).items())
                .extracting(CompanyMcpCall::id).containsExactly("c2", "c1");
        assertThat(store.query(new CompanyMcpCallQuery(null, null, null, CompanyMcpCall.STATUS_ERROR, null, null, 1, 20)).total())
                .isEqualTo(1);
        assertThat(store.query(new CompanyMcpCallQuery(null, null, null, null, now.minusSeconds(25), null, 1, 20)).items())
                .extracting(CompanyMcpCall::id).containsExactly("c3", "c2");
        assertThat(store.query(new CompanyMcpCallQuery(null, null, null, null, null, now.minusSeconds(15), 1, 20)).items())
                .extracting(CompanyMcpCall::id).containsExactly("c2", "c1");
    }
}
