package com.superagent.observability;

import com.superagent.api.observability.ObsBreakdownRowDto;
import com.superagent.api.observability.ObsCostInsightsDto;
import com.superagent.api.observability.ObsQualityBreakdownDto;
import com.superagent.api.observability.ObsRoutingDto;
import com.superagent.api.observability.ObsRoutingRowDto;
import com.superagent.api.observability.ObsTrendRowDto;
import com.superagent.core.observability.CostRollup;
import com.superagent.core.observability.LatencyRollup;
import com.superagent.core.observability.ObsStatsStore;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.task.TaskModelChoice;
import com.superagent.core.task.TaskModelChoiceStore;
import com.superagent.core.task.TaskStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The overview's drill-downs and the cost, quality, routing and trend views, aggregated in the database. */
@Service
public class ObsInsightsService {

    private static final int MAX_DAYS = 90;
    /** A task costing this many times the median is listed as an anomaly. */
    static final double ANOMALY_TIMES = 3;
    static final int GROUPS = 100;
    /** Routing reads each task's model decisions one by one: at most this many tasks per view. */
    static final int ROUTING_TASKS = 2_000;
    private static final String NONE = "（无）";

    private final ObservabilityStore store;
    private final ObsStatsStore stats;
    private TaskModelChoiceStore choices; // null in tests: no routing view

    public ObsInsightsService(ObservabilityStore store, TaskStore tasks, ObsStatsStore stats) {
        this.store = store;
        this.stats = stats;
    }

    @Autowired(required = false)
    void setChoices(TaskModelChoiceStore choices) {
        this.choices = choices;
    }

    /** {@code by}: user | project | agent | model | step; the {@link #GROUPS} costliest slices. */
    public List<ObsBreakdownRowDto> breakdown(Instant from, Instant to, String by) {
        Instant[] w = window(from, to);
        ObsStatsStore.Dimension dim;
        try {
            dim = ObsStatsStore.Dimension.valueOf((by == null ? "user" : by.strip()).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("by 只能是 user / project / agent / model / step");
        }
        return stats.groups(w[0], w[1], dim, GROUPS).stream().map(r -> new ObsBreakdownRowDto(
                r.key() == null ? NONE : r.key(), r.traces(), r.done(), r.failed(), r.costUsd(), r.p95Ms())).toList();
    }

    /** Each quality signal's rate per kind of work and model (the task's own, as it ran). */
    public List<ObsQualityBreakdownDto> quality(Instant from, Instant to) {
        Instant[] w = window(from, to);
        return stats.quality(w[0], w[1], true).stream().map(r -> new ObsQualityBreakdownDto(
                r.flow() == null ? NONE : r.flow(), r.model() == null ? NONE : r.model(),
                r.type().toLowerCase(Locale.ROOT), r.count(), r.count() == 0 ? 0 : r.sum() / r.count())).toList();
    }

    public ObsCostInsightsDto costs(Instant from, Instant to) {
        Instant[] w = window(from, to);
        double total = stats.calls(w[0], w[1], null).costUsd();
        ObsStatsStore.CostSplit s = stats.costSplit(w[0], w[1]);
        double median = s.medianTaskUsd();
        List<ObsCostInsightsDto.Anomaly> anomalies = median <= 0 ? List.of()
                : stats.costlyTasks(w[0], w[1], median * ANOMALY_TIMES, 20).stream()
                .map(t -> new ObsCostInsightsDto.Anomaly(t.traceId(), t.title(), t.costUsd(), t.costUsd() / median))
                .toList();
        return new ObsCostInsightsDto(total, s.failedRunUsd() + s.errorCallUsd(), s.failedRunUsd(), s.errorCallUsd(),
                s.successes(), s.successes() == 0 ? 0 : s.successCostUsd() / s.successes(), median, anomalies);
    }

    /** How the range's tasks got their models, and how runs on each choice ended. */
    public ObsRoutingDto routing(Instant from, Instant to) {
        if (choices == null) {
            return new ObsRoutingDto(List.of(), 0, false);
        }
        Instant[] w = window(from, to);
        List<ObsTrace> traces = store.traces(w[0], w[1], null, null, ROUTING_TASKS + 1).stream()
                .filter(t -> "TASK".equals(t.kind())).toList();
        boolean truncated = traces.size() > ROUTING_TASKS;
        List<ObsTrace> read = truncated ? traces.subList(0, ROUTING_TASKS) : traces;
        Map<List<String>, int[]> groups = new LinkedHashMap<>();
        for (ObsTrace t : read) {
            List<TaskModelChoice> list = choices.list(t.subjectId());
            if (list.isEmpty()) {
                continue;
            }
            TaskModelChoice last = list.stream().filter(c -> !TaskModelChoice.BY_REVIEWER.equals(c.by()))
                    .reduce((a, b) -> b).orElse(list.get(list.size() - 1));
            int[] n = groups.computeIfAbsent(List.of(blank(last.by()), blank(last.model()), blank(last.tier())),
                    k -> new int[3]);
            n[0]++;
            if (t.status() == ObsStatus.OK) n[1]++;
            if (t.status() == ObsStatus.ERROR) n[2]++;
        }
        List<ObsRoutingRowDto> rows = new ArrayList<>();
        groups.forEach((k, n) -> rows.add(new ObsRoutingRowDto(k.get(0), k.get(1), k.get(2), n[0], n[1], n[2])));
        rows.sort(Comparator.comparingInt(ObsRoutingRowDto::count).reversed());
        return new ObsRoutingDto(rows, read.size(), truncated);
    }

    /** Daily cost and p95 from the rollups: up to their retention (13 months by default), not the detail's. */
    public List<ObsTrendRowDto> trend(int days) {
        Instant to = Instant.now();
        Instant from = to.minus(Duration.ofDays(Math.max(1, Math.min(days, 400))));
        Map<Instant, double[]> cost = new java.util.TreeMap<>();
        for (CostRollup r : store.costRollups("DAY", from, to, 20_000)) {
            double[] v = cost.computeIfAbsent(r.bucketStart().truncatedTo(ChronoUnit.DAYS), k -> new double[2]);
            v[0] += r.calls();
            v[1] += r.costUsd();
        }
        Map<Instant, LatencyRollup> latency = new HashMap<>();
        store.latencyRollups("DAY", from, to, 1_000).stream().filter(r -> "trace".equals(r.segment()))
                .forEach(r -> latency.put(r.bucketStart().truncatedTo(ChronoUnit.DAYS), r));
        java.util.Set<Instant> daysSeen = new java.util.TreeSet<>(cost.keySet());
        daysSeen.addAll(latency.keySet());
        List<ObsTrendRowDto> rows = new ArrayList<>();
        for (Instant day : daysSeen) {
            double[] c = cost.getOrDefault(day, new double[2]);
            LatencyRollup l = latency.get(day);
            rows.add(new ObsTrendRowDto(day, (int) c[0], c[1], l == null ? 0 : l.count(), l == null ? 0 : l.p95Ms()));
        }
        return rows;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? NONE : s;
    }

    private static Instant[] window(Instant from, Instant to) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(7)) : from;
        if (start.isAfter(end)) {
            throw new IllegalArgumentException("from must be before to");
        }
        if (Duration.between(start, end).toDays() > MAX_DAYS) {
            start = end.minus(Duration.ofDays(MAX_DAYS));
        }
        return new Instant[] {start, end};
    }
}
