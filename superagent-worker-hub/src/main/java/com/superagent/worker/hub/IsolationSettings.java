package com.superagent.worker.hub;

import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.IsolationLevel;
import org.springframework.stereotype.Service;

/**
 * Which isolation level runs are expected to have: the platform's default (the operator sets it; stored with the
 * platform operator's company settings), each Worker's own desired level (on the Workers page; null: follow the
 * default), and a company's minimum (its own policy: a Worker below it takes none of the company's runs, personal
 * computers included). Any of the three may be unset, which puts no requirement.
 */
@Service
public class IsolationSettings {

    /** Platform-wide default expected level, in the operator company's settings. */
    static final String PLATFORM_DEFAULT = "isolation.default-level";
    /** A company's own minimum, in its settings. */
    static final String COMPANY_MIN = "isolation.company-min";

    private final SystemSettingStore settings;
    /** Deploy-wide fallback when the operator has not saved {@link #PLATFORM_DEFAULT}. */
    @org.springframework.beans.factory.annotation.Value("${superagent.worker.isolation.default-level:}")
    private String deployDefault = "";

    public IsolationSettings(SystemSettingStore settings) {
        this.settings = settings;
    }

    /** The platform's default expected level (saved by the operator, else the startup config); null when none. */
    public String platformDefault() {
        String saved = TenantContext.call(Company.DEFAULT_ID,
                () -> IsolationLevel.of(settings.all().get(PLATFORM_DEFAULT)));
        return saved != null ? saved : IsolationLevel.of(deployDefault);
    }

    /** Sets the platform default; null or blank clears it. Operator only (the caller checks). */
    public void setPlatformDefault(String level) {
        String valid = IsolationLevel.check(level, true);
        TenantContext.call(Company.DEFAULT_ID, () -> {
            settings.put(PLATFORM_DEFAULT, valid == null ? "" : valid);
            return null;
        });
    }

    /** The current company's minimum isolation level; null when none is set. */
    public String companyMin() {
        return IsolationLevel.of(settings.all().get(COMPANY_MIN));
    }

    /** Sets the current company's minimum; null or blank clears it. */
    public void setCompanyMin(String level) {
        String valid = IsolationLevel.check(level, true);
        settings.put(COMPANY_MIN, valid == null ? "" : valid);
    }

    /**
     * What {@code workerDesired} asks this Worker to run: the Worker's own desired level, else the platform default;
     * null when neither is set (the Worker runs at its own default level).
     */
    public String expected(String workerDesired) {
        String own = IsolationLevel.of(workerDesired);
        return own != null ? own : platformDefault();
    }

    /**
     * The levels a Worker reported it can run (its info's {@code supported}), weakest first. A Worker from before it
     * reported them is taken to run only the one level it said it runs at.
     */
    public static java.util.List<String> supported(com.superagent.core.worker.Worker w) {
        if (w == null) {
            return java.util.List.of();
        }
        try {
            com.fasterxml.jackson.databind.JsonNode info = JSON.readTree(w.info() == null ? "{}" : w.info());
            if (info.path("supported").isArray()) {
                java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
                info.path("supported").forEach(n -> {
                    String v = IsolationLevel.of(n.asText());
                    if (v != null) {
                        out.add(v);
                    }
                });
                return IsolationLevel.ALL.stream().filter(out::contains).toList();
            }
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException ignored) {
            // not JSON: fall back to what it reported as its isolation
        }
        String one = IsolationLevel.of(w.isolation());
        return one == null ? java.util.List.of() : java.util.List.of(one);
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
}
