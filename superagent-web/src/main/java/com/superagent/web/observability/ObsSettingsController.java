package com.superagent.web.observability;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.observability.ObsSettingsDto;
import com.superagent.observability.ObsCompanySettings;
import com.superagent.observability.ObsSettingsService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The company's own alert thresholds, trace push and retention. */
@RestController
public class ObsSettingsController {

    private final ObsSettingsService settings;

    public ObsSettingsController(ObsSettingsService settings) {
        this.settings = settings;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/settings")
    public ApiResponse<ObsSettingsDto> get() {
        return ApiResponse.ok(dto(settings.current()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping(ApiPaths.OBSERVABILITY + "/settings")
    public ApiResponse<ObsSettingsDto> update(@RequestBody ObsSettingsDto req, Authentication auth) {
        ObsCompanySettings next = new ObsCompanySettings(req.alertCostUsd(), req.alertCostRiseRatio(),
                req.alertTaskCostUsd(), req.alertFailureRate(),
                req.alertMinTraces(), req.alertLatencyRatio(), req.alertProviderErrorRate(), req.otlpEnabled(), req.otlpEndpoint(), null, req.detailRetentionDays(),
                req.rollupRetentionDays(), req.costStorageGbMonthUsd(), req.costExternalCallUsd(),
                req.alertQualityDrop());
        return ApiResponse.ok(dto(settings.update(auth.getName(), next, req.otlpHeaders())));
    }

    private static ObsSettingsDto dto(ObsCompanySettings s) {
        return new ObsSettingsDto(s.alertCostUsd(), s.alertCostRiseRatio(), s.alertTaskCostUsd(), s.alertFailureRate(), s.alertMinTraces(), s.alertLatencyRatio(),
                s.alertProviderErrorRate(), s.otlpEnabled(),
                s.otlpEndpoint(), List.copyOf(s.otlpHeaders().keySet()), null, s.detailRetentionDays(),
                s.rollupRetentionDays(), s.costStorageGbMonthUsd(), s.costExternalCallUsd(), s.alertQualityDrop());
    }
}
