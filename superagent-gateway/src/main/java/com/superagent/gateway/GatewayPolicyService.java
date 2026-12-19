package com.superagent.gateway;

import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.gateway.GatewayPolicy;
import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.core.gateway.GatewayReportPolicy;
import com.superagent.core.settings.SystemSettingStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Map;

/**
 * Company-scoped gateway policy on {@link SystemSettingStore}. Missing keys fall back to
 * {@link GatewayPolicy#defaults()} (limits from the deploy default when not saved).
 */
@Service
public class GatewayPolicyService implements GatewayReportPolicy {

    static final String REPORT_MODE = "gateway.report.mode";
    static final String LIMITS = "gateway.limits";

    private final SystemSettingStore store;
    private final GatewayLimits envDefaultLimits;

    @Autowired
    public GatewayPolicyService(SystemSettingStore store,
                                @Value("${superagent.gateway.default-limits:}") String envDefaultLimits) {
        this.store = store;
        this.envDefaultLimits = parseLimits(envDefaultLimits, GatewayLimits.DEFAULTS);
    }

    /** Tests without an env default. */
    public GatewayPolicyService(SystemSettingStore store) {
        this(store, "");
    }

    @Override
    public GatewayReportMode reportMode() {
        return get().reportMode();
    }

    public GatewayPolicy get() {
        Map<String, String> all = store.all();
        return new GatewayPolicy(modeVal(all.get(REPORT_MODE)), parseLimits(all.get(LIMITS), envDefaultLimits));
    }

    /** True when this company has never saved {@link #LIMITS} (the default limits apply). */
    public boolean limitsInherited() {
        return !store.all().containsKey(LIMITS);
    }

    /** Partial update including limits (null keeps what's there); all null → no store writes. */
    public GatewayPolicy update(GatewayReportMode reportMode, GatewayLimits limits) {
        if (reportMode != null) {
            store.put(REPORT_MODE, reportMode.name());
        }
        if (limits != null) {
            store.put(LIMITS, limits.userRequestsPerMinute() + "," + limits.userConcurrency() + ","
                    + limits.companyRequestsPerMinute() + "," + limits.companyConcurrency());
        }
        return get();
    }

    /** {@code userRequestsPerMinute,userConcurrency,companyRequestsPerMinute,companyConcurrency}; unreadable → fallback. */
    private static GatewayLimits parseLimits(String raw, GatewayLimits fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String[] parts = raw.split(",");
        if (parts.length != 4) {
            return fallback;
        }
        try {
            return new GatewayLimits(Integer.parseInt(parts[0].strip()), Integer.parseInt(parts[1].strip()),
                    Integer.parseInt(parts[2].strip()), Integer.parseInt(parts[3].strip()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static GatewayReportMode modeVal(String raw) {
        if (raw == null || raw.isBlank()) {
            return GatewayPolicy.DEFAULT_REPORT_MODE;
        }
        try {
            return GatewayReportMode.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return GatewayPolicy.DEFAULT_REPORT_MODE;
        }
    }
}
