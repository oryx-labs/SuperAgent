package com.superagent.gateway;

import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.gateway.GatewayPolicy;
import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayPolicyServiceTest {

    @Test
    void defaultsWhenUnset() {
        GatewayPolicyService svc = new GatewayPolicyService(new MemStore());
        TenantContext.run("co1", () -> {
            assertThat(svc.get()).isEqualTo(GatewayPolicy.defaults());
            assertThat(svc.get().reportMode()).isEqualTo(GatewayReportMode.LEGACY);
            assertThat(svc.get().limits()).isEqualTo(GatewayLimits.DEFAULTS);
            assertThat(svc.limitsInherited()).isTrue();
        });
    }

    @Test
    void updatePersistsReportModeAndLimits() {
        MemStore store = new MemStore();
        GatewayPolicyService svc = new GatewayPolicyService(store);
        TenantContext.run("co1", () -> {
            GatewayPolicy updated = svc.update(GatewayReportMode.SHADOW, new GatewayLimits(30, 2, 300, 8));
            assertThat(updated.reportMode()).isEqualTo(GatewayReportMode.SHADOW);
            assertThat(updated.limits()).isEqualTo(new GatewayLimits(30, 2, 300, 8));
            assertThat(svc.get()).isEqualTo(updated);
            assertThat(store.all()).containsEntry(GatewayPolicyService.LIMITS, "30,2,300,8");
            assertThat(svc.limitsInherited()).isFalse();

            assertThat(svc.update(GatewayReportMode.GATEWAY_PRIMARY, null).reportMode())
                    .isEqualTo(GatewayReportMode.GATEWAY_PRIMARY);
            // partial update without limits keeps them
            assertThat(svc.get().limits()).isEqualTo(new GatewayLimits(30, 2, 300, 8));
            assertThat(svc.update(null, null).reportMode()).isEqualTo(GatewayReportMode.GATEWAY_PRIMARY);
        });
    }

    @Test
    void envDefaultLimitsApplyUntilTheCompanySavesItsOwn() {
        GatewayPolicyService svc = new GatewayPolicyService(new MemStore(), "30,2,300,8");
        TenantContext.run("co1", () -> {
            assertThat(svc.get().limits()).isEqualTo(new GatewayLimits(30, 2, 300, 8));
            assertThat(svc.limitsInherited()).isTrue();
            svc.update(null, new GatewayLimits(50, 3, 500, 10));
            assertThat(svc.get().limits()).isEqualTo(new GatewayLimits(50, 3, 500, 10));
            assertThat(svc.limitsInherited()).isFalse();
        });
        // unreadable startup value falls back to the built-in limits
        GatewayPolicyService bad = new GatewayPolicyService(new MemStore(), "abc");
        TenantContext.run("co2", () -> assertThat(bad.get().limits()).isEqualTo(GatewayLimits.DEFAULTS));
    }

    @Test
    void unreadableAndOutOfRangeLimitsFallBackOrClamp() {
        MemStore store = new MemStore();
        GatewayPolicyService svc = new GatewayPolicyService(store);
        TenantContext.run("co1", () -> {
            store.put(GatewayPolicyService.LIMITS, "not,a,number,list");
            assertThat(svc.get().limits()).isEqualTo(GatewayLimits.DEFAULTS);
            store.put(GatewayPolicyService.LIMITS, "-5,0,0,999999");
            assertThat(svc.get().limits()).isEqualTo(new GatewayLimits(0, 0, 0, 1024));
        });
    }

    static final class MemStore implements SystemSettingStore {
        private final Map<String, String> map = new ConcurrentHashMap<>();

        @Override
        public Map<String, String> all() {
            return Map.copyOf(map);
        }

        @Override
        public void put(String key, String value) {
            map.put(key, value == null ? "" : value);
        }
    }
}
