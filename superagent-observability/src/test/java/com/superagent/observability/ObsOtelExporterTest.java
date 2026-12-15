package com.superagent.observability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ObsOtelExporterTest {

    private final ObjectMapper json = new ObjectMapper();
    private final ObservabilityStore store = mock(ObservabilityStore.class);
    private final ObsOtelExporter exporter = new ObsOtelExporter(store, json);

    @Test
    void exportsAValidOtlpTraceWithRootAndChildSpan() throws Exception {
        Instant started = Instant.parse("2026-01-02T03:04:05Z");
        ObsTrace trace = new ObsTrace("task:t1", "TASK", "t1", "u1", "a1", null, started,
                started.plusSeconds(20), ObsStatus.OK, Map.of("costUsd", 1.25));
        ObsSpan span = new ObsSpan("s1", "task:t1", null, ObsKind.MODEL, "claude", "execute", 1, started,
                started.plusSeconds(10), ObsStatus.OK, null, "claude", "anthropic", 10L, 20L, 0L, 0L, 1.25,
                Map.of("tool", "search"), 1);
        when(store.traces(any(), any(), isNull(), isNull(), anyInt())).thenReturn(List.of(trace));
        when(store.spansBetween(any(), any(), isNull(), anyInt())).thenReturn(List.of(span));

        JsonNode root = json.readTree(exporter.export(started, started.plusSeconds(60), 100));
        JsonNode spans = root.at("/resourceSpans/0/scopeSpans/0/spans");

        assertThat(spans).hasSize(2);
        assertThat(spans.get(0).path("traceId").asText()).matches("[0-9a-f]{32}");
        assertThat(spans.get(0).path("spanId").asText()).matches("[0-9a-f]{16}");
        assertThat(spans.get(0).path("status").path("code").asInt()).isEqualTo(1);
        assertThat(spans.get(1).path("kind").asInt()).isEqualTo(3);
        assertThat(spans.get(1).path("parentSpanId").asText()).isEqualTo(spans.get(0).path("spanId").asText());
        assertThat(spans.get(1).path("attributes").toString()).contains("gen_ai.request.model", "claude");
    }
}
