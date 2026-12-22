package com.superagent.worker.hub;

import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Persistent sandbox settings: defaults, round-trip, validation and per-company storage. */
class SandboxSettingsTest {

    private final Map<String, Map<String, String>> byCompany = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() {
            return byCompany.computeIfAbsent(TenantContext.require(), c -> new HashMap<>());
        }
        @Override public void put(String key, String value) {
            all().put(key, value);
        }
    };
    private final SandboxSettings settings = new SandboxSettings(store);

    @Test
    void defaultsKeepSandboxesUntilTheyAreStopped() {
        TenantContext.run("acme", () -> {
            assertThat(settings.idleStopMinutes()).isEqualTo(30);
            assertThat(settings.autoDestroy()).isFalse();
            assertThat(settings.destroyAfterDays()).isEqualTo(7);
            assertThat(settings.cpus()).isEqualTo(2.0);
            assertThat(settings.memoryMb()).isEqualTo(2048);
            assertThat(settings.diskGb()).isEqualTo(5);
            assertThat(settings.maxRuns()).isEqualTo(2);
            assertThat(settings.costPerHour()).isZero();
        });
    }

    @Test
    void savedValuesAreReadBackAndArePerCompany() {
        TenantContext.run("acme", () -> {
            settings.setIdleStopMinutes(0);
            settings.setAutoDestroy(true);
            settings.setDestroyAfterDays(30);
            settings.setCpus(1.5);
            settings.setMemoryMb(4096);
            settings.setDiskGb(20);
            settings.setMaxRuns(1);
            settings.setCostPerHour(0.05);

            assertThat(settings.idleStopMinutes()).isZero();
            assertThat(settings.autoDestroy()).isTrue();
            assertThat(settings.destroyAfterDays()).isEqualTo(30);
            assertThat(settings.cpus()).isEqualTo(1.5);
            assertThat(settings.memoryMb()).isEqualTo(4096);
            assertThat(settings.diskGb()).isEqualTo(20);
            assertThat(settings.maxRuns()).isEqualTo(1);
            assertThat(settings.costPerHour()).isEqualTo(0.05);
        });

        TenantContext.run("beta", () -> {
            assertThat(settings.idleStopMinutes()).isEqualTo(30);
            assertThat(settings.autoDestroy()).isFalse();
            assertThat(settings.cpus()).isEqualTo(2.0);
        });
    }

    @Test
    void outOfRangeValuesAreRejected() {
        TenantContext.run("acme", () -> {
            assertThatThrownBy(() -> settings.setIdleStopMinutes(-1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> settings.setDestroyAfterDays(0)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> settings.setCpus(0.25)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> settings.setMemoryMb(128)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> settings.setDiskGb(0)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> settings.setMaxRuns(0)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> settings.setCostPerHour(-1)).isInstanceOf(IllegalArgumentException.class);
        });
    }
}
