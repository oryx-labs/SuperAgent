package com.superagent.core.observability;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence for observability detail and queries. Everything is scoped to the current company (fail-closed);
 * rollups are added in P1. Detail is bounded by retention, so the queries take a time range and a limit.
 */
public interface ObservabilityStore {

    void saveTrace(ObsTrace trace);

    Optional<ObsTrace> findTrace(String id);

    void saveSpan(ObsSpan span);

    List<ObsSpan> spans(String traceId);

    void saveModelCall(ObsModelCall call);

    List<ObsModelCall> modelCalls(String traceId);

    void saveQuality(QualitySignal signal);

    List<QualitySignal> qualitySignals(String traceId);

    /** Traces in a range, newest first; null filters match everything. */
    List<ObsTrace> traces(Instant from, Instant to, String userId, ObsStatus status, int limit);

    /**
     * Traces that ran with the given isolation level ({@code worker.isolation} on their Worker span); null matches all.
     * Stores that can't query spans directly fall back to filtering the matching traces.
     */
    default List<ObsTrace> traces(Instant from, Instant to, String userId, ObsStatus status, String isolation, int limit) {
        List<ObsTrace> all = traces(from, to, userId, status, limit);
        if (isolation == null || isolation.isBlank()) {
            return all;
        }
        return all.stream()
                .filter(t -> spans(t.id()).stream().anyMatch(s -> isolation.equals(s.attributes().get("worker.isolation"))))
                .toList();
    }

    /** Model calls in a range, newest first. */
    List<ObsModelCall> modelCallsBetween(Instant from, Instant to, int limit);

    /** Spans in a range, optionally one kind; newest first. */
    List<ObsSpan> spansBetween(Instant from, Instant to, ObsKind kind, int limit);

    /** Quality signals in a range. */
    List<QualitySignal> qualityBetween(Instant from, Instant to, int limit);

    /** Removes detail older than the cutoff; returns traces removed. */
    int deleteDetailBefore(Instant cutoff);

    // --- rollups (P1) ---

    void saveCostRollup(CostRollup rollup);

    void saveLatencyRollup(LatencyRollup rollup);

    void saveQualityRollup(QualityRollup rollup);

    List<CostRollup> costRollups(String bucket, Instant from, Instant to, int limit);

    List<LatencyRollup> latencyRollups(String bucket, Instant from, Instant to, int limit);

    List<QualityRollup> qualityRollups(String bucket, Instant from, Instant to, int limit);

    /** Task traces started before {@code before} with no agent or project yet, newest first: the backfill's input. */
    List<ObsTrace> tracesMissingLinks(Instant before, int limit);

    void setTraceLinks(String traceId, String agentId, String projectId);

    /** Removes rollup rows whose bucket starts before the cutoff; returns rows removed. */
    int deleteRollupsBefore(Instant cutoff);

    // --- SLO (P2) ---

    Optional<ObsSlo> findSlo();

    void saveSlo(ObsSlo slo);
}
