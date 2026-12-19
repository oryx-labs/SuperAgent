package com.superagent.web.settings;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.gateway.GatewaySettingsDtos;
import com.superagent.core.gateway.GatewayLimits;
import com.superagent.core.gateway.GatewayPolicy;
import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.gateway.GatewayPolicyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * Company model-gateway policy on the existing settings surface.
 * {@code GET/PUT /api/v1/settings/gateway} — write is admin-only via {@code SecurityConfig}
 * ({@code /api/v1/settings/**}). Tenant comes from the authenticated {@code TenantContext}.
 */
@RestController
public class GatewaySettingsController {

    private final GatewayPolicyService policy;

    public GatewaySettingsController(GatewayPolicyService policy) {
        this.policy = policy;
    }

    @GetMapping(ApiPaths.SETTINGS_GATEWAY)
    public ApiResponse<GatewaySettingsDtos.View> get() {
        GatewayPolicy current = policy.get();
        return ApiResponse.ok(new GatewaySettingsDtos.View(
                current.reportMode().name(),
                limits(current.limits()),
                policy.limitsInherited()));
    }

    /** Partial update. Omitted / null fields keep their current value. */
    @PutMapping(ApiPaths.SETTINGS_GATEWAY)
    public ApiResponse<GatewaySettingsDtos.View> update(@RequestBody(required = false) GatewaySettingsDtos.Update request) {
        policy.update(reportMode(request == null ? null : request.reportMode()),
                request == null || request.limits() == null ? null : from(request.limits()));
        return get();
    }

    private static GatewayReportMode reportMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return GatewayReportMode.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("reportMode must be LEGACY, SHADOW or GATEWAY_PRIMARY");
        }
    }

    private static GatewaySettingsDtos.Limits limits(GatewayLimits l) {
        return new GatewaySettingsDtos.Limits(l.userRequestsPerMinute(), l.userConcurrency(),
                l.companyRequestsPerMinute(), l.companyConcurrency());
    }

    private static GatewayLimits from(GatewaySettingsDtos.Limits l) {
        return new GatewayLimits(l.userRequestsPerMinute(), l.userConcurrency(),
                l.companyRequestsPerMinute(), l.companyConcurrency());
    }
}
