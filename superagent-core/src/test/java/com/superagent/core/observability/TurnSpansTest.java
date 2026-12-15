package com.superagent.core.observability;

import com.superagent.core.timing.TurnTiming;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TurnSpansTest {

    @Test
    void aTurnBecomesModelCliStartRetryAndToolSpansUnderOneParent() {
        List<ObsSpan> spans = new ArrayList<>();
        SpanRecorder recorder = new SpanRecorder() {
            @Override public TraceHandle startTrace(ObsTrace trace) { return SpanRecorder.noop().startTrace(trace); }
            @Override public SpanHandle startSpan(ObsSpan span) { spans.add(span); return SpanRecorder.noop().startSpan(span); }
            @Override public void modelCall(ObsModelCall call) { }
            @Override public void quality(QualitySignal signal) { }
        };
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        TurnTiming timing = new TurnTiming("s1", "m1", null, start, start.plusSeconds(30), 1_000, 2_000, 5_000,
                4_000, 10_000, 6_000, 500, 2, List.of(new TurnTiming.ToolTime("read_link", 3, 4_000)), 1_500);

        String parent = TurnSpans.record(recorder, "turn:s1:m1", timing, "claude", "reply", Map.of("x", 1),
                ObsStatus.OK);

        assertThat(spans).extracting(ObsSpan::kind)
                .containsExactly(ObsKind.MODEL, ObsKind.CLI_START, ObsKind.RETRY, ObsKind.TOOL);
        assertThat(spans.get(0).id()).isEqualTo(parent);
        assertThat(spans.subList(1, 4)).allSatisfy(s -> {
            assertThat(s.parentSpanId()).isEqualTo(parent);
            assertThat(s.attributes()).containsEntry("x", 1);
        });
        ObsSpan cli = spans.get(1);
        assertThat(cli.startedAt()).isEqualTo(start.plusMillis(1_000));
        assertThat(cli.endedAt()).isEqualTo(start.plusMillis(1_000 + 1_500 + 2_000));
        assertThat(spans.get(2).status()).isEqualTo(ObsStatus.ERROR);
    }
}
