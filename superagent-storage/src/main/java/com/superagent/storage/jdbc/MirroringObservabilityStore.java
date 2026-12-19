package com.superagent.storage.jdbc;

import com.superagent.core.observability.CostRollup;
import com.superagent.core.observability.LatencyRollup;
import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSlo;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.observability.QualityRollup;
import com.superagent.core.observability.QualitySignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * PostgreSQL stays the source of truth and the query path; traces, spans, model calls and quality signals are also written
 * to ClickHouse when the optional analytics backend is on. A mirror failure never fails the write that matters.
 */
class MirroringObservabilityStore implements ObservabilityStore {

    private static final Logger log = LoggerFactory.getLogger(MirroringObservabilityStore.class);

    private final ObservabilityStore primary;
    private final ClickHouseObsMirror mirror;
    private final AtomicLong mirrorFailures = new AtomicLong();

    MirroringObservabilityStore(ObservabilityStore primary, ClickHouseObsMirror mirror) {
        this.primary = primary;
        this.mirror = mirror;
    }

    @Override
    public void saveTrace(ObsTrace trace) {
        primary.saveTrace(trace);
        mirror(() -> mirror.saveTrace(trace));
    }

    @Override
    public Optional<ObsTrace> findTrace(String id) {
        return primary.findTrace(id);
    }

    @Override
    public void saveSpan(ObsSpan span) {
        primary.saveSpan(span);
        mirror(() -> mirror.saveSpan(span));
    }

    private void mirror(Runnable write) {
        try {
            write.run();
        } catch (RuntimeException e) {
            long n = mirrorFailures.incrementAndGet();
            if (n == 1 || n % 100 == 0) {
                log.warn("ClickHouse observability mirror failed ({} times): {}", n, e.getMessage());
            }
        }
    }

    @Override
    public List<ObsSpan> spans(String traceId) {
        return primary.spans(traceId);
    }

    @Override
    public void saveModelCall(ObsModelCall call) {
        primary.saveModelCall(call);
        mirror(() -> mirror.saveModelCall(call));
    }

    @Override
    public List<ObsModelCall> modelCalls(String traceId) {
        return primary.modelCalls(traceId);
    }

    @Override
    public void saveQuality(QualitySignal signal) {
        primary.saveQuality(signal);
        mirror(() -> mirror.saveQuality(signal));
    }

    @Override
    public List<QualitySignal> qualitySignals(String traceId) {
        return primary.qualitySignals(traceId);
    }

    @Override
    public List<ObsTrace> traces(Instant from, Instant to, String userId, ObsStatus status, int limit) {
        return primary.traces(from, to, userId, status, limit);
    }

    @Override
    public List<ObsTrace> traces(Instant from, Instant to, String userId, ObsStatus status, String isolation, int limit) {
        return primary.traces(from, to, userId, status, isolation, limit);
    }

    @Override
    public List<ObsModelCall> modelCallsBetween(Instant from, Instant to, int limit) {
        return primary.modelCallsBetween(from, to, limit);
    }

    @Override
    public List<ObsSpan> spansBetween(Instant from, Instant to, ObsKind kind, int limit) {
        return primary.spansBetween(from, to, kind, limit);
    }

    @Override
    public List<QualitySignal> qualityBetween(Instant from, Instant to, int limit) {
        return primary.qualityBetween(from, to, limit);
    }

    @Override
    public int deleteDetailBefore(Instant cutoff) {
        return primary.deleteDetailBefore(cutoff);
    }

    @Override
    public void saveCostRollup(CostRollup rollup) {
        primary.saveCostRollup(rollup);
    }

    @Override
    public void saveLatencyRollup(LatencyRollup rollup) {
        primary.saveLatencyRollup(rollup);
    }

    @Override
    public void saveQualityRollup(QualityRollup rollup) {
        primary.saveQualityRollup(rollup);
    }

    @Override
    public List<CostRollup> costRollups(String bucket, Instant from, Instant to, int limit) {
        return primary.costRollups(bucket, from, to, limit);
    }

    @Override
    public List<LatencyRollup> latencyRollups(String bucket, Instant from, Instant to, int limit) {
        return primary.latencyRollups(bucket, from, to, limit);
    }

    @Override
    public List<QualityRollup> qualityRollups(String bucket, Instant from, Instant to, int limit) {
        return primary.qualityRollups(bucket, from, to, limit);
    }

    @Override
    public List<ObsTrace> tracesMissingLinks(Instant before, int limit) {
        return primary.tracesMissingLinks(before, limit);
    }

    @Override
    public void setTraceLinks(String traceId, String agentId, String projectId) {
        primary.setTraceLinks(traceId, agentId, projectId);
    }

    @Override
    public int deleteRollupsBefore(Instant cutoff) {
        return primary.deleteRollupsBefore(cutoff);
    }

    @Override
    public Optional<ObsSlo> findSlo() {
        return primary.findSlo();
    }

    @Override
    public void saveSlo(ObsSlo slo) {
        primary.saveSlo(slo);
    }
}
