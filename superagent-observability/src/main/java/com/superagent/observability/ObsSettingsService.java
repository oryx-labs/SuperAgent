package com.superagent.observability;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.net.EgressGuard;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.settings.SystemSettingStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;

/** Reads and writes {@link ObsCompanySettings} for the current company; nothing here is global. */
@Service
public class ObsSettingsService {

    static final String COST = "obs.alert.cost-usd";
    static final String FAILURE = "obs.alert.failure-rate";
    static final String COST_RISE = "obs.alert.cost-rise-ratio";
    static final String TASK_COST = "obs.alert.task-cost-usd";
    static final String MIN_TRACES = "obs.alert.min-traces";
    static final String LATENCY = "obs.alert.latency-ratio";
    static final String PROVIDER = "obs.alert.provider-error-rate";
    static final String OTLP_ENABLED = "obs.otlp.enabled";
    static final String OTLP_ENDPOINT = "obs.otlp.endpoint";
    static final String OTLP_HEADERS = "obs.otlp.headers";
    static final String DETAIL_DAYS = "obs.retention.detail-days";
    static final String ROLLUP_DAYS = "obs.retention.rollup-days";
    static final String STORAGE_PRICE = "obs.cost.storage-gb-month-usd";
    static final String EXTERNAL_PRICE = "obs.cost.external-call-usd";
    static final String QUALITY_DROP = "obs.alert.quality-drop";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> HEADERS = new TypeReference<>() { };

    private final SystemSettingStore settings;
    private final SecretCipher cipher;
    private AuditRecorder audit; // null in tests

    // Deploy defaults used until the company saves its own retention.
    @org.springframework.beans.factory.annotation.Value("${superagent.observability.retention-detail-days:30}")
    private int defaultDetailDays = ObsCompanySettings.DEFAULT_DETAIL_DAYS;
    @org.springframework.beans.factory.annotation.Value("${superagent.observability.retention-rollup-days:396}")
    private int defaultRollupDays = ObsCompanySettings.DEFAULT_ROLLUP_DAYS;

    public ObsSettingsService(SystemSettingStore settings, SecretCipher cipher) {
        this.settings = settings;
        this.cipher = cipher;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    public ObsCompanySettings current() {
        Map<String, String> all = settings.all();
        return new ObsCompanySettings(dbl(all.get(COST)), dbl(all.get(COST_RISE)), dbl(all.get(TASK_COST)),
                dbl(all.get(FAILURE)), integer(all.get(MIN_TRACES)),
                dbl(all.get(LATENCY)), dbl(all.get(PROVIDER)), Boolean.parseBoolean(all.get(OTLP_ENABLED)), all.get(OTLP_ENDPOINT), headers(all.get(OTLP_HEADERS)),
                days(all.get(DETAIL_DAYS), defaultDetailDays), days(all.get(ROLLUP_DAYS), defaultRollupDays),
                dbl(all.get(STORAGE_PRICE)),
                dbl(all.get(EXTERNAL_PRICE)), dbl(all.get(QUALITY_DROP)));
    }

    /**
     * Saves the company's settings. {@code headers} null keeps the stored ones (the page never sees their values);
     * an endpoint must be a public address, since a company's own admin chooses where the server connects.
     */
    public ObsCompanySettings update(String actor, ObsCompanySettings next, Map<String, String> headers) {
        if (!next.otlpEndpoint().isEmpty()) {
            EgressGuard.PUBLIC_ONLY.check(next.otlpEndpoint());
        }
        settings.put(COST, String.valueOf(next.alertCostUsd()));
        settings.put(FAILURE, String.valueOf(next.alertFailureRate()));
        settings.put(COST_RISE, String.valueOf(next.alertCostRiseRatio()));
        settings.put(TASK_COST, String.valueOf(next.alertTaskCostUsd()));
        settings.put(MIN_TRACES, String.valueOf(next.alertMinTraces()));
        settings.put(LATENCY, String.valueOf(next.alertLatencyRatio()));
        settings.put(PROVIDER, String.valueOf(next.alertProviderErrorRate()));
        settings.put(OTLP_ENABLED, String.valueOf(next.otlpEnabled()));
        settings.put(OTLP_ENDPOINT, next.otlpEndpoint());
        if (headers != null) {
            settings.put(OTLP_HEADERS, headers.isEmpty() ? null : encrypt(headers));
        }
        settings.put(DETAIL_DAYS, String.valueOf(next.detailRetentionDays()));
        settings.put(ROLLUP_DAYS, String.valueOf(next.rollupRetentionDays()));
        settings.put(STORAGE_PRICE, String.valueOf(next.costStorageGbMonthUsd()));
        settings.put(EXTERNAL_PRICE, String.valueOf(next.costExternalCallUsd()));
        settings.put(QUALITY_DROP, String.valueOf(next.alertQualityDrop()));
        if (audit != null) {
            audit.record(actor, "observability.settings", "observability", null, null,
                    "otlp " + (next.pushes() ? "on" : "off") + ", detail " + next.detailRetentionDays() + "d");
        }
        return current();
    }

    private String encrypt(Map<String, String> headers) {
        try {
            return cipher.encrypt(JSON.writeValueAsString(headers));
        } catch (Exception e) {
            throw new IllegalStateException("cannot encode the OTLP headers", e);
        }
    }

    private Map<String, String> headers(String stored) {
        if (stored == null || stored.isBlank()) {
            return Map.of();
        }
        try {
            return JSON.readValue(cipher.decrypt(stored), HEADERS);
        } catch (Exception e) {
            throw new IllegalStateException("cannot read the stored OTLP headers", e);
        }
    }

    private static double dbl(String v) {
        try {
            return v == null || v.isBlank() ? 0 : Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int integer(String v) {
        try {
            return v == null || v.isBlank() ? 0 : Integer.parseInt(v.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** A saved retention in days; unset or unreadable falls back to the deploy default (at least 1). */
    private static int days(String v, int fallback) {
        int days = integer(v);
        if (days > 0) {
            return days;
        }
        return fallback > 0 ? fallback : ObsCompanySettings.DEFAULT_DETAIL_DAYS;
    }
}
