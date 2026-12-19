package com.superagent.observability;

import com.superagent.api.observability.ObsSummaryDto;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.observability.ObsStatsStore;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The company's own alerts, each on its own threshold (0: off), checked hourly from aggregates the database computes:
 * cost over an amount, cost risen against the week before, a single task's cost, failure rate, latency against the
 * week before, and a model provider failing.
 */
@Component
public class ObsAlertDetectors {

    private static final Logger log = LoggerFactory.getLogger(ObsAlertDetectors.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
    /** A provider is judged only once it has failed this many times in the hour. */
    static final int PROVIDER_MIN_FAILURES = 5;

    private final ObsQueryService query;
    private final CompanyStore companies;
    private final NotificationPublisher publisher;
    private final ObsProperties props;
    private final ObsSettingsService settings;
    private final ObservabilityStore store;
    private final ObsStatsStore stats;

    public ObsAlertDetectors(ObsQueryService query, CompanyStore companies, NotificationPublisher publisher,
                             ObsProperties props, ObsSettingsService settings, ObservabilityStore store,
                             ObsStatsStore stats) {
        this.query = query;
        this.companies = companies;
        this.publisher = publisher;
        this.props = props;
        this.settings = settings;
        this.store = store;
        this.stats = stats;
    }


    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(cron = "${superagent.observability.alert-cron:0 15 * * * *}")
    public void tick() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:obs-alerts", java.time.Duration.ofMinutes(10),
                this::tickOnce);
    }

    private void tickOnce() {
        if (!props.isEnabled()) {
            return;
        }
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::evaluate);
            } catch (RuntimeException e) {
                log.warn("observability alerts for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }

    void evaluate() {
        ObsCompanySettings s = settings.current();
        Instant now = Instant.now();
        costAmount(s, now);
        costRise(s, now);
        taskCost(s, now);
        failureRate(s, now);
        qualityRegression(s, now);
        latency(s, now);
        providers(s, now);
    }

    /** A kind of work's cost must have moved at least this much for a quality drop to be linked to it. */
    static final double COST_MOVED = 0.10;

    /**
     * The last day against the week before, per kind of work: success down while what a success costs moved. A cheaper
     * run that fails more is the shape of a saving that went too far, so the two are read together, not separately.
     */
    private void qualityRegression(ObsCompanySettings s, Instant now) {
        if (s.alertQualityDrop() <= 0) {
            return;
        }
        Instant dayAgo = now.minus(Duration.ofDays(1));
        Map<String, ObsStatsStore.FlowBaselineRow> baseline =
                byFlow(stats.flowBaseline(now.minus(Duration.ofDays(8)), dayAgo));
        for (var e : byFlow(stats.flowBaseline(dayAgo, now)).entrySet()) {
            String flow = e.getKey();
            ObsStatsStore.FlowBaselineRow recent = e.getValue();
            ObsStatsStore.FlowBaselineRow before = baseline.get(flow);
            String fingerprint = "obs:quality-cost:" + flow;
            if (before == null || recent.traces() < s.alertMinTraces() || before.traces() < s.alertMinTraces()) {
                continue;
            }
            double recentSuccess = (double) recent.done() / recent.traces();
            double beforeSuccess = (double) before.done() / before.traces();
            double drop = beforeSuccess - recentSuccess;
            double recentPer = recent.done() == 0 ? recent.costUsd() : recent.costUsd() / recent.done();
            double beforePer = before.done() == 0 ? before.costUsd() : before.costUsd() / before.done();
            double change = beforePer <= 0 ? 0 : (recentPer - beforePer) / beforePer;
            // Points, with a hair of tolerance: 40/40 − 36/40 lands just under 0.1 in binary floating point.
            if (drop + 1e-9 >= s.alertQualityDrop() && Math.abs(change) >= COST_MOVED) {
                publisher.publish(NotificationMessage.alert("observability", NotificationSeverity.MAJOR,
                        String.format(Locale.ROOT, "「%s」成功率从 %.0f%% 降到 %.0f%%，同时每成功任务成本%s %.0f%%",
                                flow, beforeSuccess * 100, recentSuccess * 100, change < 0 ? "下降" : "上升",
                                Math.abs(change) * 100),
                        String.format(Locale.ROOT, "最近 24 小时 %d 条、每成功 $%.2f；前 7 天 %d 条、每成功 $%.2f。"
                                        + "到「可观测 → 模型」的基线校准看升档与返工，确认省下来的钱是不是质量换来的。",
                                recent.traces(), recentPer, before.traces(), beforePer), fingerprint));
            } else {
                publisher.resolve(fingerprint, "「" + flow + "」的成功率已回到基线附近。");
            }
        }
    }

    private static Map<String, ObsStatsStore.FlowBaselineRow> byFlow(java.util.List<ObsStatsStore.FlowBaselineRow> rows) {
        Map<String, ObsStatsStore.FlowBaselineRow> out = new TreeMap<>();
        rows.forEach(r -> out.put(r.flow(), r));
        return out;
    }

    private void costAmount(ObsCompanySettings s, Instant now) {
        if (s.alertCostUsd() <= 0) {
            return;
        }
        double cost = stats.calls(now.minus(Duration.ofHours(24)), now, null).costUsd();
        String fingerprint = "obs:cost:" + DAY.format(now);
        if (cost >= s.alertCostUsd()) {
            publisher.publish(NotificationMessage.alert("observability", NotificationSeverity.MAJOR,
                    String.format(Locale.ROOT, "过去 24 小时模型成本 $%.2f，超过阈值 $%.2f", cost, s.alertCostUsd()),
                    "到「可观测 → 成本」看构成：模型、花在失败上的钱、成本异常的任务。", fingerprint));
        } else {
            publisher.resolve(fingerprint, "过去 24 小时成本已回落到阈值以下。");
        }
    }

    /** The last 24 hours against the daily average of the 7 days before; quiet weeks (under $1 a day) are skipped. */
    private void costRise(ObsCompanySettings s, Instant now) {
        if (s.alertCostRiseRatio() <= 0) {
            return;
        }
        Instant dayAgo = now.minus(Duration.ofDays(1));
        double today = stats.calls(dayAgo, now, null).costUsd();
        double perDay = stats.calls(now.minus(Duration.ofDays(8)), dayAgo, null).costUsd() / 7;
        if (perDay < 1) {
            return;
        }
        double ratio = today / perDay;
        if (ratio >= s.alertCostRiseRatio()) {
            publisher.publish(NotificationMessage.alert("observability", NotificationSeverity.MAJOR,
                    String.format(Locale.ROOT, "模型成本是前一周日均的 %.1f 倍", ratio),
                    String.format(Locale.ROOT, "最近 24 小时 $%.2f，前 7 天日均 $%.2f。到「可观测 → 总览」按人、项目、模型下钻看是哪里多了。",
                            today, perDay), "obs:cost-rise"));
        } else {
            publisher.resolve("obs:cost-rise", "模型成本已回到前一周的水平。");
        }
    }

    /** Each task over the threshold is its own alert, raised once (the notification module drops repeats). */
    private void taskCost(ObsCompanySettings s, Instant now) {
        if (s.alertTaskCostUsd() <= 0) {
            return;
        }
        for (var t : stats.costlyTasks(now.minus(Duration.ofDays(1)), now, s.alertTaskCostUsd(), 20)) {
            publisher.publish(NotificationMessage.alert("observability", NotificationSeverity.MINOR,
                    String.format(Locale.ROOT, "任务「%s」成本 $%.2f，超过单任务阈值 $%.2f", t.title(), t.costUsd(),
                            s.alertTaskCostUsd()),
                    "在「可观测 → 任务 X-ray」打开 " + t.traceId() + "，看是哪一步、哪个模型花的。",
                    "obs:task-cost:" + t.traceId()));
        }
    }

    private void failureRate(ObsCompanySettings s, Instant now) {
        if (s.alertFailureRate() <= 0) {
            return;
        }
        ObsSummaryDto summary = query.summary(now.minus(Duration.ofHours(24)), now, null);
        if (summary.traces() < s.alertMinTraces()) {
            return;
        }
        double failedShare = 1 - summary.successRate();
        if (failedShare >= s.alertFailureRate()) {
            publisher.publish(NotificationMessage.alert("observability", NotificationSeverity.MAJOR,
                    String.format(Locale.ROOT, "过去 24 小时任务失败率 %.1f%%，高于阈值 %.1f%%",
                            failedShare * 100, s.alertFailureRate() * 100),
                    "到「可观测 → 质量」看工作类型和模型；样本 " + summary.traces() + " 条。", "obs:failure"));
        } else {
            publisher.resolve("obs:failure", "过去 24 小时失败率已回落到阈值以下。");
        }
    }

    /** The last day's p95 against the week before it; both need enough runs to mean anything. */
    private void latency(ObsCompanySettings s, Instant now) {
        if (s.alertLatencyRatio() <= 0) {
            return;
        }
        ObsSummaryDto recent = query.summary(now.minus(Duration.ofDays(1)), now, null);
        ObsSummaryDto baseline = query.summary(now.minus(Duration.ofDays(8)), now.minus(Duration.ofDays(1)), null);
        if (recent.traces() < s.alertMinTraces() || baseline.traces() < s.alertMinTraces() || baseline.p95Ms() <= 0) {
            return;
        }
        double ratio = (double) recent.p95Ms() / baseline.p95Ms();
        if (ratio >= s.alertLatencyRatio()) {
            publisher.publish(NotificationMessage.alert("observability", NotificationSeverity.MINOR,
                    String.format(Locale.ROOT, "任务 p95 耗时变慢到 %.1f 倍", ratio),
                    "最近 24 小时 p95 " + seconds(recent.p95Ms()) + "，前 7 天 " + seconds(baseline.p95Ms())
                            + "。到「可观测 → 总览」按步骤下钻，看是模型、CLI 启动还是 Worker 慢了。", "obs:latency"));
        } else {
            publisher.resolve("obs:latency", "任务 p95 耗时已回到基线附近。");
        }
    }

    /** Each provider's model calls of the last hour, counted in the database; a failed share over the threshold. */
    private void providers(ObsCompanySettings s, Instant now) {
        if (s.alertProviderErrorRate() <= 0) {
            return;
        }
        Instant hourAgo = now.minus(Duration.ofHours(1));
        Map<String, int[]> by = new TreeMap<>();
        for (var r : stats.models(hourAgo, now)) {
            int[] n = by.computeIfAbsent(provider(r.provider(), r.model()), k -> new int[2]);
            n[0] += r.calls();
            n[1] += r.errors();
        }
        by.forEach((provider, n) -> {
            String fingerprint = "obs:provider:" + provider;
            double share = n[0] == 0 ? 0 : (double) n[1] / n[0];
            if (n[1] >= PROVIDER_MIN_FAILURES && share >= s.alertProviderErrorRate()) {
                publisher.publish(NotificationMessage.alert("observability", NotificationSeverity.MAJOR,
                        String.format(Locale.ROOT, "模型提供方 %s 最近 1 小时失败 %.0f%%", provider, share * 100),
                        "共 " + n[0] + " 次调用，失败 " + n[1] + " 次（最近的失败：" + recentCodes(provider, hourAgo, now)
                                + "）。可能是超时、限流或 Key 失效，到「模型」页检查这个提供方的 Key 和额度。",
                        fingerprint));
            } else if (n[0] >= PROVIDER_MIN_FAILURES) {
                publisher.resolve(fingerprint, "模型提供方 " + provider + " 调用已恢复正常。");
            }
        });
    }

    /** The error codes of the provider's most recent failures, for the alert text only. */
    private String recentCodes(String provider, Instant from, Instant to) {
        String codes = store.modelCallsBetween(from, to, 500).stream()
                .filter(c -> c.status() == ObsStatus.ERROR && provider.equals(provider(c.provider(), c.model())))
                .map(c -> c.errorCode() == null ? "unknown" : c.errorCode())
                .collect(Collectors.groupingBy(c -> c, Collectors.counting()))
                .entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(3)
                .map(e -> e.getKey() + " ×" + e.getValue()).collect(Collectors.joining("、"));
        return codes.isEmpty() ? "未记录错误码" : codes;
    }

    private static String provider(String provider, String model) {
        String key = provider == null || provider.isBlank() ? model : provider;
        return key == null || key.isBlank() ? "unknown" : key;
    }

    private static String seconds(long ms) {
        return String.format(Locale.ROOT, "%.1fs", ms / 1000.0);
    }
}
