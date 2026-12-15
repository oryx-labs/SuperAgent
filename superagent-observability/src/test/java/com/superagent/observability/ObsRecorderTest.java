package com.superagent.observability;

import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsModelCall;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import com.superagent.core.observability.QualitySignal;
import com.superagent.core.observability.QualityType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** The recorder batches what callers produce; flushing proves the writes reach the store. */
class ObsRecorderTest {

    @Test
    void traceSpanCallAndSignalReachTheStore() {
        ObservabilityStore store = mock(ObservabilityStore.class);
        ObsProperties props = new ObsProperties();
        props.setToolSampleRate(1);
        ObsRecorder recorder = new ObsRecorder(store, props);

        recorder.startTrace(new ObsTrace("task:t1", "TASK", "t1", "u1", null, null, Instant.now(), null,
                ObsStatus.RUNNING, Map.of())).end(ObsStatus.OK, Map.of("costUsd", 1.0));
        var span = recorder.startSpan(new ObsSpan("s1", "task:t1", null, ObsKind.TOOL, "search", null, 1,
                Instant.now(), null, ObsStatus.RUNNING, null, null, null, null, null, null, null, null, Map.of(), 1));
        span.attribute("q", "x").model("claude", "anthropic", 10, 20, 0, 0, 0.5);
        span.end(ObsStatus.OK);
        recorder.modelCall(new ObsModelCall("c1", "task:t1", "s1", "claude", "anthropic", Map.of(), 10, 20, 0, 0,
                0.5, 100, 500, ObsStatus.OK, null, Instant.now()));
        recorder.quality(new QualitySignal("q1", "task:t1", "t1", QualityType.SUCCESS, 1, "SYSTEM", 1.0,
                Instant.now()));

        recorder.flush();

        verify(store, atLeastOnce()).saveTrace(any());
        verify(store, atLeastOnce()).saveSpan(any());
        verify(store, atLeastOnce()).saveModelCall(any());
        verify(store, atLeastOnce()).saveQuality(any());
    }
}
