package com.superagent.storage.jdbc;

import com.superagent.core.proxyconfirm.ConfirmType;
import com.superagent.core.proxyconfirm.ProxyConfirmRecord;
import com.superagent.core.proxyconfirm.ProxyConfirmRule;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(InCompany.class)
class ProxyConfirmStoreTest {

    @Test
    void rulesAndRecordsStayInTheirCompany() {
        PgProxyConfirmStore store = new PgProxyConfirmStore(PgTestDb.fresh("proxy"));
        Instant t = Instant.now();
        store.saveRule(new ProxyConfirmRule("ada", "", true, Set.of(ConfirmType.TASK_PARAMS), t));
        store.saveRule(new ProxyConfirmRule("ada", "p1", false, Set.of(), t));
        store.saveRecord(new ProxyConfirmRecord("r1", "ada", "", ConfirmType.TASK_PARAMS, "task", "t1", "no open items", false,
                ProxyConfirmRecord.CONFIRMED, t));
        store.saveRecord(new ProxyConfirmRecord("r1", "ada", "", ConfirmType.TASK_PARAMS, "task", "t1", "no open items", false,
                ProxyConfirmRecord.REVOKED, t));

        assertThat(store.findRule("ada", "").orElseThrow().types()).containsExactly(ConfirmType.TASK_PARAMS);
        assertThat(store.findRule("ada", "p1").orElseThrow().enabled()).isFalse();
        assertThat(store.findRecord("r1").orElseThrow().status()).isEqualTo(ProxyConfirmRecord.REVOKED);
        assertThat(store.records("ada", 10)).hasSize(1);
        assertThat(store.records(null, 10)).hasSize(1);

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.findRule("ada", "")).isEmpty();
            assertThat(store.findRecord("r1")).isEmpty();
            assertThat(store.records(null, 10)).isEmpty();
        });
        store.deleteRule("ada", "p1");
        assertThat(store.findRule("ada", "p1")).isEmpty();
    }
}
