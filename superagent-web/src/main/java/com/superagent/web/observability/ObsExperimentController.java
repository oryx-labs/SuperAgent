package com.superagent.web.observability;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.observability.ObsExperimentAssignDto;
import com.superagent.api.observability.ObsExperimentConfigDto;
import com.superagent.api.observability.ObsExperimentRowDto;
import com.superagent.api.observability.ObsExperimentVerdictDto;
import com.superagent.core.observability.ObsExperimentConfig;
import com.superagent.observability.ObsExperimentService;
import com.superagent.observability.ObsQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Cohort comparison and the deterministic assignment helper experiments use. */
@RestController
public class ObsExperimentController {

    private final ObsQueryService query;
    private final ObsExperimentService experiments;

    public ObsExperimentController(ObsQueryService query, ObsExperimentService experiments) {
        this.query = query;
        this.experiments = experiments;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/experiment")
    public ApiResponse<ObsExperimentConfigDto> config() {
        return ApiResponse.ok(dto(experiments.config()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping(ApiPaths.OBSERVABILITY + "/experiment")
    public ApiResponse<ObsExperimentConfigDto> update(@RequestBody ObsExperimentConfigDto req) {
        ObsExperimentConfig saved = experiments.update(new ObsExperimentConfig(req.key(), req.enabled(),
                req.modelA(), req.modelB(), req.shareB()));
        return ApiResponse.ok(dto(saved));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/experiments")
    public ApiResponse<List<ObsExperimentRowDto>> rows(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(query.experiments(from, to));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.OBSERVABILITY + "/experiments/verdict")
    public ApiResponse<List<ObsExperimentVerdictDto>> verdicts(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(experiments.verdicts(query.experiments(from, to)));
    }

    private static ObsExperimentConfigDto dto(ObsExperimentConfig c) {
        return new ObsExperimentConfigDto(c.key(), c.enabled(), c.modelA(), c.modelB(), c.shareB());
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping(ApiPaths.OBSERVABILITY + "/experiments/assign")
    public ApiResponse<ObsExperimentAssignDto> assign(@RequestParam String key, @RequestParam String unit) {
        return ApiResponse.ok(new ObsExperimentAssignDto(key, unit, experiments.assign(key, unit)));
    }
}
