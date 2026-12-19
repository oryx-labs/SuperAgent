package com.superagent.gateway;

import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared tenant store (same shape as JDBC {@code system_setting}): saving the gateway policy for company A
 * must not affect B, and gateway eligibility does not depend on company settings at all.
 */
class GatewayCompanyRollbackTest {

    @Test
    void policySavedForALeavesBOnItsOwnValues() {
        TenantSettingStore store = new TenantSettingStore();
        GatewayPolicyService policy = new GatewayPolicyService(store);
        ModelRunGrants grants = new ModelRunGrants(Clock.systemUTC());

        TenantContext.run("co-a", () -> policy.update(GatewayReportMode.SHADOW, new GatewayLimits(10, 1, 100, 4)));
        TenantContext.run("co-b", () -> {
            assertThat(policy.get().reportMode()).isEqualTo(GatewayReportMode.LEGACY);
            assertThat(policy.limitsInherited()).isTrue();
            assertThat(grants.serves("deepseek")).isTrue();
        });
        TenantContext.run("co-a", () -> {
            assertThat(policy.get().reportMode()).isEqualTo(GatewayReportMode.SHADOW);
            assertThat(policy.get().limits()).isEqualTo(new GatewayLimits(10, 1, 100, 4));
        });
    }

    /** One map per company_id from {@link TenantContext}, like production JDBC settings. */
    static final class TenantSettingStore implements SystemSettingStore {
        private final Map<String, Map<String, String>> byCompany = new ConcurrentHashMap<>();

        @Override
        public Map<String, String> all() {
            return Map.copyOf(byCompany.computeIfAbsent(TenantContext.require(), c -> new ConcurrentHashMap<>()));
        }

        @Override
        public void put(String key, String value) {
            byCompany.computeIfAbsent(TenantContext.require(), c -> new ConcurrentHashMap<>())
                    .put(key, value == null ? "" : value);
        }
    }
}
