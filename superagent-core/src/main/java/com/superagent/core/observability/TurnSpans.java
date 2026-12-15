package com.superagent.core.observability;

import com.superagent.core.timing.TurnTiming;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One model turn (a task step or a chat reply) as spans: the turn itself ({@link ObsKind#MODEL}), the CLI starting
 * ({@link ObsKind#CLI_START}), attempts that failed and ran again ({@link ObsKind#RETRY}) and each tool it used.
 * Task and chat both record through here, so their X-rays read the same.
 */
public final class TurnSpans {

    private TurnSpans() {
    }

    /** Returns the turn span's id, the parent of the rest. */
    public static String record(SpanRecorder recorder, String traceId, TurnTiming timing, String model, String label,
                                Map<String, Object> extra, ObsStatus status) {
        Map<String, Object> common = extra == null ? Map.of() : extra;
        String turnId = UUID.randomUUID().toString();
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("totalMs", timing.totalMs());
        attributes.put("prepMs", timing.prepMs());
        attributes.put("dispatchMs", timing.dispatchMs());
        attributes.put("startupMs", timing.startupMs());
        attributes.put("modelMs", timing.modelMs());
        attributes.put("toolsMs", timing.toolsMs());
        attributes.put("outputMs", timing.outputMs());
        attributes.put("retryMs", timing.retryMs());
        attributes.put("attempts", timing.attempts());
        attributes.putAll(common);
        recorder.startSpan(new ObsSpan(turnId, traceId, null, ObsKind.MODEL, label == null ? "turn" : label, label,
                Math.max(1, timing.attempts()), timing.startedAt(), timing.finishedAt(),
                status == null ? ObsStatus.OK : status, null, model, null, null, null, null, null, null,
                attributes, 1));

        long startMs = timing.dispatchMs() + timing.startupMs();
        if (startMs > 0) {
            Instant from = timing.startedAt().plusMillis(timing.prepMs());
            recorder.startSpan(child(turnId, traceId, ObsKind.CLI_START, "cli start", label, from,
                    from.plusMillis(startMs), ObsStatus.OK,
                    merge(common, Map.of("dispatchMs", timing.dispatchMs(), "startupMs", timing.startupMs()))));
        }
        if (timing.retryMs() > 0 || timing.attempts() > 1) {
            Instant end = timing.finishedAt().minusMillis(timing.saveMs());
            recorder.startSpan(child(turnId, traceId, ObsKind.RETRY, "retry", label,
                    end.minusMillis(timing.retryMs()), end, ObsStatus.ERROR,
                    merge(common, Map.of("attempts", timing.attempts(), "retryMs", timing.retryMs()))));
        }
        for (TurnTiming.ToolTime tool : timing.tools()) {
            recorder.startSpan(child(turnId, traceId, ObsKind.TOOL, tool.name(), label, timing.startedAt(),
                    timing.finishedAt(), ObsStatus.OK, merge(common, Map.of("calls", tool.count(), "ms", tool.ms()))));
        }
        return turnId;
    }

    private static ObsSpan child(String parent, String traceId, ObsKind kind, String name, String step, Instant from,
                                 Instant to, ObsStatus status, Map<String, Object> attributes) {
        return new ObsSpan(UUID.randomUUID().toString(), traceId, parent, kind, name, step, 1, from, to, status, null,
                null, null, null, null, null, null, null, attributes, 1);
    }

    private static Map<String, Object> merge(Map<String, Object> a, Map<String, Object> b) {
        Map<String, Object> out = new LinkedHashMap<>(a);
        out.putAll(b);
        return out;
    }
}
