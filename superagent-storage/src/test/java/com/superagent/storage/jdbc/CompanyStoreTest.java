package com.superagent.storage.jdbc;

import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CompanyStoreTest {

    @Test
    void savesAndReplacesCompanies() {
        JdbcCompanyStore store = new JdbcCompanyStore(PgTestDb.fresh("company"));
        Company acme = store.save(new Company("acme", "Acme", true, null, null, null));
        store.save(new Company("beta", "Beta", true, null, null, null));
        store.save(new Company("acme", "Acme Ltd", false, "v1:key", null, null, null, "u-owner",
                acme.createdAt(), null));

        assertThat(store.list()).extracting(Company::id).containsExactly("acme", "beta");
        assertThat(store.find("acme")).hasValueSatisfying(c -> {
            assertThat(c.name()).isEqualTo("Acme Ltd");
            assertThat(c.enabled()).isFalse();
            assertThat(c.dataKeyCipher()).isEqualTo("v1:key");
            assertThat(c.ownerUserId()).isEqualTo("u-owner");
        });
        assertThat(store.find("nope")).isEmpty();
    }

    @Test
    void contextFailsClosedAndRestoresTheOuterCompany() {
        assertThatThrownBy(TenantContext::require).isInstanceOf(IllegalStateException.class);
        TenantContext.run("acme", () -> {
            Runnable later = TenantContext.wrap(() -> assertThat(TenantContext.require()).isEqualTo("acme"));
            TenantContext.run("beta", () -> {
                assertThat(TenantContext.require()).isEqualTo("beta");
                later.run();
            });
            assertThat(TenantContext.require()).isEqualTo("acme");
        });
        assertThat(TenantContext.current()).isEmpty();
    }
}
