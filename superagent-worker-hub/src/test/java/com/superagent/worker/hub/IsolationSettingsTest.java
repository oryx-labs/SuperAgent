package com.superagent.worker.hub;

import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.Worker;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Isolation policy: platform default (operator's), company minimum (its own), and what a Worker says it can run. */
class IsolationSettingsTest {

    /** Per-company settings, like the real store: keyed by the company the caller runs in. */
    private final Map<String, Map<String, String>> byCompany = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() {
            return byCompany.computeIfAbsent(TenantContext.require(), c -> new HashMap<>());
        }
        @Override public void put(String key, String value) {
            all().put(key, value);
        }
    };
    private final IsolationSettings settings = new IsolationSettings(store);

    @Test
    void thePlatformDefaultLivesWithTheOperator() {
        TenantContext.run("acme", () -> settings.setPlatformDefault("docker"));

        assertThat(TenantContext.call("acme", settings::platformDefault)).isEqualTo("docker");
        assertThat(byCompany.get(com.superagent.core.tenant.Company.DEFAULT_ID))
                .containsEntry(IsolationSettings.PLATFORM_DEFAULT, "docker");
        assertThat(byCompany.getOrDefault("acme", Map.of())).doesNotContainKey(IsolationSettings.PLATFORM_DEFAULT);

        TenantContext.run("acme", () -> settings.setPlatformDefault(null));
        assertThat(TenantContext.call("acme", settings::platformDefault)).isNull();
    }

    @Test
    void theDeployDefaultAppliesUntilTheOperatorSavesOne() {
        org.springframework.test.util.ReflectionTestUtils.setField(settings, "deployDefault", "bwrap");
        assertThat(TenantContext.call("acme", settings::platformDefault)).isEqualTo("bwrap");
        assertThat(settings.expected(null)).isEqualTo("bwrap");

        TenantContext.run("acme", () -> settings.setPlatformDefault("docker"));
        assertThat(TenantContext.call("acme", settings::platformDefault)).isEqualTo("docker");

        TenantContext.run("acme", () -> settings.setPlatformDefault(null));
        assertThat(TenantContext.call("acme", settings::platformDefault)).isEqualTo("bwrap");
    }

    @Test
    void aCompanysMinimumIsItsOwn() {
        TenantContext.run("acme", () -> settings.setCompanyMin("bwrap"));

        assertThat(TenantContext.call("acme", settings::companyMin)).isEqualTo("bwrap");
        assertThat(TenantContext.call("beta", settings::companyMin)).isNull();
    }

    @Test
    void theExpectedLevelIsTheWorkersOwnElseThePlatformDefault() {
        assertThat(settings.expected("gvisor")).isEqualTo("gvisor");
        TenantContext.run("acme", () -> settings.setPlatformDefault("docker"));
        assertThat(settings.expected(null)).isEqualTo("docker");
        assertThat(settings.expected("bwrap")).isEqualTo("bwrap");
        assertThat(settings.expected("unknown")).isEqualTo("docker");
    }

    @Test
    void supportedComesFromTheReportedListElseTheSingleLevel() {
        Worker withList = worker("bwrap", "{\"isolation\":\"bwrap\",\"supported\":[\"docker\",\"bwrap\",\"none\"]}");
        assertThat(IsolationSettings.supported(withList)).containsExactly("none", "bwrap", "docker");

        Worker before = worker("gvisor", "{\"isolation\":\"gvisor\"}");
        assertThat(IsolationSettings.supported(before)).containsExactly("gvisor");

        Worker nothing = worker(null, "{}");
        assertThat(IsolationSettings.supported(nothing)).isEmpty();
    }

    private static Worker worker(String isolation, String info) {
        return new Worker("w1", Worker.Kind.SHARED, "w", isolation, 4, Worker.State.ONLINE, "1", info, Instant.now(),
                Instant.now());
    }
}
