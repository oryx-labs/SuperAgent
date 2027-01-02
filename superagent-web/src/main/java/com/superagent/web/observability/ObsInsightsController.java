package com.superagent.web.observability;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.observability.ObsBaselineDto;
import com.superagent.api.observability.ObsBreakdownRowDto;
import com.superagent.api.observability.ObsCostInsightsDto;
import com.superagent.api.observability.ObsFlowRoutingDto;
import com.superagent.api.observability.ObsOutcomeRowDto;
import com.superagent.api.observability.ObsOutcomeTaskDto;
import com.superagent.api.observability.ObsQualityBreakdownDto;
import com.superagent.api.observability.ObsRoutingDto;
import com.superagent.api.observability.ObsTrendRowDto;
import com.superagent.observability.ObsInsightsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Drill-downs of the overview and the quality, cost, routing and trend views; admins only. */
@RestController
@PreAuthorize("hasRole('ADMIN')")
public class ObsInsightsController {

    private final ObsInsightsService insights;

    public ObsInsightsController(ObsInsightsService insights) {
        this.insights = insights;
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/breakdown")
    public ApiResponse<List<ObsBreakdownRowDto>> breakdown(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "user") String by) {
        return ApiResponse.ok(insights.breakdown(from, to, by));
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/quality/breakdown")
    public ApiResponse<List<ObsQualityBreakdownDto>> quality(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(insights.quality(from, to));
    }

    /** {@code by}: model | project | user. */
    @GetMapping(ApiPaths.OBSERVABILITY + "/quality/outcomes")
    public ApiResponse<List<ObsOutcomeRowDto>> outcomes(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "model") String by) {
        return ApiResponse.ok(insights.outcomes(from, to, by));
    }

    /** The tasks behind one count of {@link #outcomes}: its row's {@code flow} and {@code key}, and the signal. */
    @GetMapping(ApiPaths.OBSERVABILITY + "/quality/outcomes/tasks")
    public ApiResponse<List<ObsOutcomeTaskDto>> outcomeTasks(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam String flow, @RequestParam(defaultValue = "model") String by, @RequestParam String key,
            @RequestParam String type) {
        return ApiResponse.ok(insights.outcomeTasks(from, to, flow, by, key, type));
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/costs/insights")
    public ApiResponse<ObsCostInsightsDto> costs(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(insights.costs(from, to));
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/flows")
    public ApiResponse<List<ObsFlowRoutingDto>> flows(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(insights.flowRouting(from, to));
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/cache")
    public ApiResponse<List<com.superagent.api.observability.ObsCacheRowDto>> cache(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(insights.cache(from, to));
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/baseline")
    public ApiResponse<ObsBaselineDto> baseline(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(insights.baseline(from, to));
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/routing")
    public ApiResponse<ObsRoutingDto> routing(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(insights.routing(from, to));
    }

    @GetMapping(ApiPaths.OBSERVABILITY + "/trend")
    public ApiResponse<List<ObsTrendRowDto>> trend(@RequestParam(defaultValue = "90") int days) {
        return ApiResponse.ok(insights.trend(days));
    }
}
