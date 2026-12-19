package com.superagent.observability;

import com.superagent.core.observability.CostRollup;
import com.superagent.core.observability.LatencyRollup;
import com.superagent.core.observability.ObsStatsStore;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.observability.QualityRollup;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Daily rollups, aggregated in the database: what the overview and trend read once the detail is past its retention.
 * Within the retention the pages aggregate the detail directly, so there is no hourly rollup.
 */
@Component
public class ObsRollupJob {

    private static final Logger log = LoggerFactory.getLogger(ObsRollupJob.class);
    static final String DAY = "DAY";

    private final ObservabilityStore store;
    private final ObsStatsStore stats;
    private final CompanyStore companies;
    private final ObsProperties props;

    public ObsRollupJob(ObservabilityStore store, ObsStatsStore stats, CompanyStore companies, ObsProperties props) {
        this.store = store;
        this.stats = stats;
        this.companies = companies;
        this.props = props;
    }


    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(cron = "${superagent.observability.rollup-daily-cron:0 10 0 * * *}")
    public void daily() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:obs-rollup", Duration.ofMinutes(30), this::dailyOnce);
    }

    private void dailyOnce() {
        if (!props.isEnabled()) {
            return;
        }
        Instant end = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant start = end.minus(Duration.ofDays(1));
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), () -> compute(start, end));
            } catch (RuntimeException e) {
                log.warn("observability rollup for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }

    /** One day; {@code to} is exclusive, so a call at midnight belongs to the next day. */
    void compute(Instant from, Instant to) {
        Instant last = to.minusMillis(1);
        Map<String, long[]> tokens = new LinkedHashMap<>();
        Map<String, double[]> cost = new LinkedHashMap<>();
        for (var r : stats.models(from, last)) {
            String model = r.model() == null ? "" : r.model();
            long[] t = tokens.computeIfAbsent(model, k -> new long[3]);
            t[0] += r.calls();
            t[1] += r.tokensIn();
            t[2] += r.tokensOut();
            cost.computeIfAbsent(model, k -> new double[1])[0] += r.costUsd();
        }
        tokens.forEach((model, t) -> store.saveCostRollup(new CostRollup(from, DAY, model, (int) t[0], cost.get(model)[0],
                t[1], t[2])));

        ObsStatsStore.Latency l = stats.latency(from, last);
        if (l.count() > 0) {
            store.saveLatencyRollup(new LatencyRollup(from, DAY, "trace", l.count(), l.p50Ms(), l.p95Ms(), l.p99Ms()));
        }

        for (var q : stats.quality(from, last, true)) {
            store.saveQualityRollup(new QualityRollup(from, DAY, q.flow(), q.model(), q.type(), q.count(), q.sum()));
        }
    }
}
