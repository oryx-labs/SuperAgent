package com.superagent.observability;

import com.superagent.api.observability.ObsSloDto;
import com.superagent.api.observability.ObsSloUpdateDto;
import com.superagent.api.observability.ObsSummaryDto;
import com.superagent.core.observability.ObsSlo;
import com.superagent.core.observability.ObservabilityStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

/** Computes the company's SLO from the same summary the overview uses; stores only the target, not the result. */
@Service
public class ObsSloService {

    private final ObservabilityStore store;
    private final ObsQueryService query;

    public ObsSloService(ObservabilityStore store, ObsQueryService query) {
        this.store = store;
        this.query = query;
    }

    public ObsSloDto status() {
        return evaluate(store.findSlo().orElse(ObsSlo.defaults()));
    }

    public ObsSloDto update(ObsSloUpdateDto req) {
        ObsSlo slo = new ObsSlo(req.name(), req.windowDays(), req.targetSuccessRate(), req.p95BudgetMs(),
                req.enabled());
        store.saveSlo(slo);
        return evaluate(slo);
    }

    private ObsSloDto evaluate(ObsSlo slo) {
        Instant to = Instant.now();
        Instant from = to.minus(Duration.ofDays(slo.windowDays()));
        ObsSummaryDto summary = query.summary(from, to, null);

        double budget = Math.max(0.0001, 1 - slo.targetSuccessRate());
        double used = Math.max(0, 1 - summary.successRate());
        double remaining = (budget - used) / budget;
        boolean successOk = summary.successRate() >= slo.targetSuccessRate();
        boolean latencyOk = slo.p95BudgetMs() <= 0 || summary.p95Ms() <= slo.p95BudgetMs();
        String status;
        if (!slo.enabled()) {
            status = "off";
        } else if (summary.traces() == 0) {
            status = "no_data";
        } else if (successOk && latencyOk) {
            status = "healthy";
        } else if (successOk || latencyOk) {
            status = "at_risk";
        } else {
            status = "breach";
        }
        return new ObsSloDto(slo.name(), slo.windowDays(), slo.targetSuccessRate(), slo.p95BudgetMs(), slo.enabled(),
                from, to, summary.traces(), summary.successRate(), summary.p95Ms(), remaining, status);
    }
}
