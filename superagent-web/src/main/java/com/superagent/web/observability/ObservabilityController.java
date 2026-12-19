package com.superagent.web.observability;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.observability.ObsCostRowDto;
import com.superagent.api.observability.ObsModelRowDto;
import com.superagent.api.observability.ObsQualityRowDto;
import com.superagent.api.observability.ObsSloDto;
import com.superagent.api.observability.ObsSloUpdateDto;
import com.superagent.api.observability.ObsSummaryDto;
import com.superagent.api.observability.ObsTraceDto;
import com.superagent.core.observability.ObsStatus;
import com.superagent.observability.ObsQueryService;
import com.superagent.observability.ObsSloService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Task X-ray and the company's cost / model / quality views. */
@RestController
public class ObservabilityController {

    private final ObsQueryService obs;
    private final ObsSloService slo;

    public ObservabilityController(ObsQueryService obs, ObsSloService slo) {
        this.obs = obs;
        this.slo = slo;
    }

    /** The task's own X-ray; the service checks that the viewer owns it unless an admin. */
    @GetMapping(ApiPaths.OBSERVABILITY + "/tasks/{taskId}/trace")
    public ApiResponse<ObsTraceDto> trace(@PathVariable String taskId, Authentication auth) {
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return ApiResponse.ok(obs.trace(taskId, auth.getName(), admin));
    }

    /** A trace by id (a chat reply's is {@code turn:<session>:<reply>}); its owner or an admin. */
    @GetMapping(ApiPaths.OBSERVABILITY + "/trace")
    public ApiResponse<ObsTraceDto> traceById(@RequestParam String id, Authentication auth) {
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return ApiResponse.ok(obs.traceById(id, auth.getName(), admin));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/summary")
    public ApiResponse<ObsSummaryDto> summary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String userId) {
        return ApiResponse.ok(obs.summary(from, to, userId));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/slo")
    public ApiResponse<ObsSloDto> slo() {
        return ApiResponse.ok(slo.status());
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping(ApiPaths.OBSERVABILITY + "/slo")
    public ApiResponse<ObsSloDto> updateSlo(@RequestBody ObsSloUpdateDto req) {
        return ApiResponse.ok(slo.update(req));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/models")
    public ApiResponse<List<ObsModelRowDto>> models(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(obs.models(from, to));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/quality")
    public ApiResponse<List<ObsQualityRowDto>> quality(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(obs.quality(from, to));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/costs")
    public ApiResponse<List<ObsCostRowDto>> costs(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(obs.costs(from, to));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/traces")
    public ApiResponse<List<ObsTraceDto>> traces(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String isolation,
            @RequestParam(defaultValue = "100") int limit) {
        ObsStatus parsed = status == null || status.isBlank() ? null
                : ObsStatus.valueOf(status.strip().toUpperCase(java.util.Locale.ROOT));
        return ApiResponse.ok(obs.search(from, to, userId, parsed, isolation, limit));
    }
}
