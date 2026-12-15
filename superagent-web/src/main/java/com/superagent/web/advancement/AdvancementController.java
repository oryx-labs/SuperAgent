package com.superagent.web.advancement;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.advancement.AdvancementRunDto;
import com.superagent.orchestrator.advance.AdvancementService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The caller's automated-advancement records, and the switch that stops it for them. */
@RestController
public class AdvancementController {

    private final AdvancementService service;

    public AdvancementController(AdvancementService service) {
        this.service = service;
    }

    @GetMapping(ApiPaths.ADVANCEMENT + "/runs")
    public ApiResponse<List<AdvancementRunDto>> runs(@RequestParam(defaultValue = "50") int limit,
                                                     Authentication auth) {
        return ApiResponse.ok(service.runs(auth.getName(), limit));
    }

    /** One click stops all automated advancement for the caller (proxy confirmation off); reversible. */
    @PostMapping(ApiPaths.ADVANCEMENT + "/stop")
    public ApiResponse<com.superagent.api.proxyconfirm.ProxyConfirmDtos.RuleDto> stop(Authentication auth) {
        return ApiResponse.ok(service.stopAll(auth.getName()));
    }
}
