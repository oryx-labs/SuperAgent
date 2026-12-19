package com.superagent.observability;

import com.superagent.core.net.EgressDeniedException;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.settings.SystemSettingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Thresholds, push target and retention are the company's own; header values never come back out in clear. */
class ObsSettingsServiceTest {

    private final Map<String, String> stored = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() { return Map.copyOf(stored); }
        @Override public void put(String key, String value) {
            if (value == null) stored.remove(key); else stored.put(key, value);
        }
    };

    private ObsSettingsService service(Path dir) {
        return new ObsSettingsService(store, new SecretCipher("", dir.resolve("secret.key").toString()));
    }

    @Test
    void headersAreEncryptedKeptWhenOmittedAndClearedWhenEmpty(@TempDir Path dir) {
        ObsSettingsService service = service(dir);
        ObsCompanySettings next = new ObsCompanySettings(50, 0, 0, 0.3, 10, 1.5, 0.2, true, "https://example.com/v1/traces",
                null, 14, 200);

        service.update("admin", next, Map.of("Authorization", "Bearer abc"));

        assertThat(stored.get(ObsSettingsService.OTLP_HEADERS)).doesNotContain("abc");
        ObsCompanySettings read = service.current();
        assertThat(read.otlpHeaders()).containsEntry("Authorization", "Bearer abc");
        assertThat(read.alertCostUsd()).isEqualTo(50);
        assertThat(read.alertFailureRate()).isCloseTo(0.3, within(1e-9));
        assertThat(read.detailRetentionDays()).isEqualTo(14);
        assertThat(read.pushes()).isTrue();

        service.update("admin", next, null);
        assertThat(service.current().otlpHeaders()).containsKey("Authorization");

        service.update("admin", next, Map.of());
        assertThat(service.current().otlpHeaders()).isEmpty();
    }

    @Test
    void resourcePricesAreKeptAndNegativeOnesBecomeUnpriced(@TempDir Path dir) {
        ObsSettingsService service = service(dir);
        service.update("admin", new ObsCompanySettings(0, 0, 0, 0, 0, 0, 0, false, "", null, 0, 0, 0.08, 0.002),
                null);

        ObsCompanySettings read = service.current();
        assertThat(read.costStorageGbMonthUsd()).isEqualTo(0.08);
        assertThat(read.costExternalCallUsd()).isEqualTo(0.002);

        service.update("admin", new ObsCompanySettings(0, 0, 0, 0, 0, 0, 0, false, "", null, 0, 0, -1, -1), null);

        assertThat(service.current().costStorageGbMonthUsd()).isZero();
        assertThat(service.current().costExternalCallUsd()).isZero();
    }

    @Test
    void anInternalCollectorIsRefusedAndNothingIsSaved(@TempDir Path dir) {
        ObsSettingsService service = service(dir);
        ObsCompanySettings internal = new ObsCompanySettings(0, 0, 0, 0, 0, 0, 0, true, "http://127.0.0.1:4318/v1/traces",
                null, 0, 0);

        assertThatThrownBy(() -> service.update("admin", internal, null)).isInstanceOf(EgressDeniedException.class);
        assertThat(stored).isEmpty();
        assertThat(service.current()).isEqualTo(ObsCompanySettings.defaults());
    }

    @Test
    void retentionFallsBackToTheDeployDefaultsUntilTheCompanySavesItsOwn(@TempDir Path dir) {
        ObsSettingsService service = service(dir);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "defaultDetailDays", 14);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "defaultRollupDays", 200);
        assertThat(service.current().detailRetentionDays()).isEqualTo(14);
        assertThat(service.current().rollupRetentionDays()).isEqualTo(200);

        service.update("admin", new ObsCompanySettings(0, 0, 0, 0, 0, 0, 0, false, "", null, 7, 90), null);
        assertThat(service.current().detailRetentionDays()).isEqualTo(7);
        assertThat(service.current().rollupRetentionDays()).isEqualTo(90);
    }

    @Test
    void retentionUsesTheCompanysOwnDays(@TempDir Path dir) {
        ObsSettingsService service = service(dir);
        service.update("admin", new ObsCompanySettings(0, 0, 0, 0, 0, 0, 0, false, "", null, 7, 90), null);
        ObservabilityStore obs = mock(ObservabilityStore.class);
        ObsRetention retention = new ObsRetention(obs, null, new ObsProperties(), service);

        var detail = org.mockito.ArgumentCaptor.forClass(Instant.class);
        var rollup = org.mockito.ArgumentCaptor.forClass(Instant.class);
        when(obs.deleteDetailBefore(any())).thenReturn(0);
        com.superagent.core.tenant.TenantContext.run("acme", retention::clean);
        Instant after = Instant.now();

        verify(obs).deleteDetailBefore(detail.capture());
        verify(obs).deleteRollupsBefore(rollup.capture());
        assertThat(Duration.between(detail.getValue(), after).toDays()).isEqualTo(7);
        assertThat(Duration.between(rollup.getValue(), after).toDays()).isEqualTo(90);
    }
}
