package com.superagent.observability;

import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.SpanHandle;
import com.superagent.core.observability.SpanRecorder;
import com.superagent.core.observability.TraceHandle;
import com.superagent.core.tenant.TenantContext;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records asynchronously: a bounded queue and one writer thread, so an instrumented call never waits on the database.
 * When the queue is full the write is dropped and counted — the run matters more than its telemetry.
 */
@Component
public class ObsRecorder implements SpanRecorder {

    private static final Logger log = LoggerFactory.getLogger(ObsRecorder.class);

    private final ObservabilityStore store;
    private final ObsProperties props;
    private final BlockingQueue<Runnable> queue;
    private final AtomicLong dropped = new AtomicLong();
    /** Per company, so its overview can say its numbers are missing writes; since this process started. */
    private final Map<String, AtomicLong> droppedBy = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean running;
    private Thread worker;

    public ObsRecorder(ObservabilityStore store, ObsProperties props) {
        this.store = store;
        this.props = props;
        this.queue = new ArrayBlockingQueue<>(Math.max(100, props.getQueueSize()));
    }

    @PostConstruct
    void start() {
        if (!props.isEnabled() || running) {
            return;
        }
        running = true;
        worker = new Thread(this::drainLoop, "obs-writer");
        worker.setDaemon(true);
        worker.start();
    }

    @PreDestroy
    void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
    }

    @Override
    public TraceHandle startTrace(ObsTrace trace) {
        if (!props.isEnabled()) {
            return SpanRecorder.noop().startTrace(trace);
        }
        ObsTrace runningTrace = new ObsTrace(trace.id(), trace.kind(), trace.subjectId(), trace.userId(),
                trace.agentId(), trace.projectId(), trace.startedAt(), null, ObsStatus.RUNNING, trace.summary());
        enqueue(() -> store.saveTrace(runningTrace));
        return new TraceHandle() {
            @Override
            public String id() {
                return runningTrace.id();
            }

            @Override
            public void end(ObsStatus status, Map<String, Object> summary) {
                enqueue(() -> store.saveTrace(runningTrace.ended(status, summary)));
            }
        };
    }

    @Override
    public SpanHandle startSpan(ObsSpan span) {
        if (!props.isEnabled()) {
            return SpanRecorder.noop().startSpan(span);
        }
        double rate = effectiveSampleRate(span.kind());
        boolean sampled = sampled(span, rate);
        ObsSpan runningSpan = span.withSampleRate(rate);
        if (sampled) {
            enqueue(() -> store.saveSpan(runningSpan));
        }
        return new SpanHandle() {

            private ObsSpan current = runningSpan;
            private String error;
            private boolean ended;

            @Override
            public String id() {
                return current.id();
            }

            @Override
            public SpanHandle attribute(String key, Object value) {
                current = current.withAttribute(key, value);
                return this;
            }

            @Override
            public SpanHandle model(String model, String provider, long in, long out, long cacheRead, long cacheWrite,
                                    Double costUsd) {
                current = current.withModel(model, provider, in, out, cacheRead, cacheWrite, costUsd);
                return this;
            }

            @Override
            public SpanHandle error(String code) {
                error = code;
                return this;
            }

            @Override
            public void end(ObsStatus status) {
                if (ended) {
                    return;
                }
                ended = true;
                ObsSpan done = current.ended(status, error);
                long duration = Duration.between(done.startedAt(), done.endedAt()).toMillis();
                boolean keep = sampled || status == ObsStatus.ERROR || duration >= props.getSlowMs();
                if (!keep) {
                    return;
                }
                ObsSpan row = sampled ? done : done.withSampleRate(1);
                enqueue(() -> store.saveSpan(row));
            }
        };
    }

    @Override
    public void modelCall(ObsModelCall call) {
        if (props.isEnabled()) {
            enqueue(() -> store.saveModelCall(call));
        }
    }

    @Override
    public void quality(QualitySignal signal) {
        if (props.isEnabled()) {
            enqueue(() -> store.saveQuality(signal));
        }
    }

    /** Writes dropped because the queue was full; shown on the page so a missing span is explainable. */
    public long dropped() {
        return dropped.get();
    }

    /** The current company's dropped writes since this server started. */
    public long droppedForCompany(String company) {
        AtomicLong n = company == null ? null : droppedBy.get(company);
        return n == null ? 0 : n.get();
    }

    /** Test seam: run what is queued now. */
    void flush() {
        List<Runnable> batch = new ArrayList<>();
        queue.drainTo(batch);
        batch.forEach(this::run);
    }

    /** High-frequency spans are sampled; the rate falls as the write queue fills, never below 5% of the base. */
    double effectiveSampleRate(ObsKind kind) {
        if (!highFrequency(kind)) {
            return 1;
        }
        double base = Math.max(0, Math.min(1, props.getToolSampleRate()));
        if (base >= 1) {
            return 1;
        }
        int capacity = Math.max(1, props.getQueueSize());
        double fill = queue.size() / (double) capacity;
        double pressure = Math.max(0.1, Math.min(0.99, props.getSamplePressure()));
        if (fill <= pressure) {
            return base;
        }
        double factor = Math.max(0.05, (1 - fill) / (1 - pressure));
        return base * factor;
    }

    /** Deterministic per trace and kind: a sampled tool call keeps its sibling spans for the same trace. */
    private static boolean sampled(ObsSpan span, double rate) {
        if (rate >= 1) {
            return true;
        }
        if (rate <= 0) {
            return false;
        }
        int hash = Objects.hashCode(span.traceId() != null ? span.traceId() : span.id());
        hash = 31 * hash + span.kind().ordinal();
        hash ^= hash >>> 16;
        return Math.floorMod(hash, 10_000) < Math.round(rate * 10_000);
    }

    private static boolean highFrequency(ObsKind kind) {
        return kind == ObsKind.TOOL || kind == ObsKind.MCP || kind == ObsKind.HTTP || kind == ObsKind.DB;
    }

    private void enqueue(Runnable work) {
        String company = TenantContext.current().orElse(null);
        Runnable wrapped = company == null ? work : () -> TenantContext.run(company, work);
        if (!queue.offer(wrapped)) {
            if (company != null) {
                droppedBy.computeIfAbsent(company, k -> new AtomicLong()).incrementAndGet();
            }
            long n = dropped.incrementAndGet();
            if (n % 1_000 == 1) {
                log.warn("observability queue full; {} writes dropped", n);
            }
        }
    }

    private void drainLoop() {
        while (running || !queue.isEmpty()) {
            try {
                Runnable first = queue.poll(1, TimeUnit.SECONDS);
                if (first == null) {
                    continue;
                }
                List<Runnable> batch = new ArrayList<>(Math.max(1, props.getBatchSize()));
                batch.add(first);
                queue.drainTo(batch, Math.max(0, props.getBatchSize() - 1));
                batch.forEach(this::run);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void run(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("observability write failed: {}", e.getMessage(), e);
        }
    }
}
