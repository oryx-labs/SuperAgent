package com.superagent.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.observability.ObsKind;
import com.superagent.core.observability.ObsSpan;
import com.superagent.core.observability.ObsStatus;
import com.superagent.core.observability.ObsTrace;
import com.superagent.core.observability.ObservabilityStore;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Turns our trace / span model into OTLP JSON (the shape an OpenTelemetry Collector accepts). */
@Service
public class ObsOtelExporter {

    private static final int MAX_SPANS_PER_TRACE = 2_000;

    private final ObservabilityStore store;
    private final ObjectMapper json;
    private com.superagent.core.audit.AuditRecorder audit; // null in tests

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(com.superagent.core.audit.AuditRecorder audit) {
        this.audit = audit;
    }

    /** A person taking the company's traces out: recorded, since it carries who ran what and what it cost. */
    public String exportFor(String actor, Instant from, Instant to, int limit) {
        String body = export(from, to, limit);
        if (audit != null) {
            audit.record(actor, "observability.export", "observability", null, null,
                    "OTLP " + from + " .. " + to + ", limit " + limit);
        }
        return body;
    }

    public ObsOtelExporter(ObservabilityStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    /** Detail for a range, newest traces first. */
    public String export(Instant from, Instant to, int limit) {
        List<ObsTrace> traces = store.traces(from, to, null, null, Math.min(5_000, Math.max(1, limit)));
        Map<String, List<ObsSpan>> spansByTrace = new LinkedHashMap<>();
        for (ObsSpan span : store.spansBetween(from, to, null, 50_000)) {
            spansByTrace.computeIfAbsent(span.traceId(), k -> new ArrayList<>()).add(span);
        }
        ObjectNode root = json.createObjectNode();
        ObjectNode resourceSpans = root.putArray("resourceSpans").addObject();
        ObjectNode resource = resourceSpans.putObject("resource");
        ArrayNode resourceAttrs = resource.putArray("attributes");
        attribute(resourceAttrs, "service.name", "superagent");

        ObjectNode scopeSpans = resourceSpans.putArray("scopeSpans").addObject();
        scopeSpans.putObject("scope").put("name", "superagent.observability");
        ArrayNode spans = scopeSpans.putArray("spans");

        for (ObsTrace trace : traces) {
            addRoot(spans, trace);
            List<ObsSpan> detail = spansByTrace.getOrDefault(trace.id(), List.of());
            for (int i = 0; i < detail.size() && i < MAX_SPANS_PER_TRACE; i++) {
                addSpan(spans, trace, detail.get(i));
            }
        }
        try {
            return json.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not serialize OTLP export", e);
        }
    }

    /** A synthetic root keeps a trace visible even when every child span was sampled away. */
    private void addRoot(ArrayNode spans, ObsTrace trace) {
        ObjectNode span = spans.addObject();
        span.put("traceId", hex(trace.id(), 16));
        span.put("spanId", hex(trace.id() + ":root", 8));
        span.put("name", trace.kind().toLowerCase(Locale.ROOT) + " " + safe(trace.subjectId(), trace.id()));
        span.put("kind", 1);
        span.put("startTimeUnixNano", nanos(trace.startedAt()));
        span.put("endTimeUnixNano", nanos(trace.endedAt() == null ? Instant.now() : trace.endedAt()));
        ArrayNode attrs = span.putArray("attributes");
        attribute(attrs, "obs.trace.kind", trace.kind());
        attribute(attrs, "obs.subject.id", trace.subjectId());
        attribute(attrs, "obs.user.id", trace.userId());
        attribute(attrs, "obs.agent.id", trace.agentId());
        attribute(attrs, "obs.project.id", trace.projectId());
        for (Map.Entry<String, Object> e : trace.summary().entrySet()) {
            attribute(attrs, "obs.summary." + e.getKey(), e.getValue());
        }
        status(span, trace.status(), null);
    }

    private void addSpan(ArrayNode spans, ObsTrace trace, ObsSpan source) {
        ObjectNode span = spans.addObject();
        span.put("traceId", hex(trace.id(), 16));
        span.put("spanId", hex(source.id(), 8));
        span.put("parentSpanId", source.parentSpanId() == null || source.parentSpanId().isBlank()
                ? hex(trace.id() + ":root", 8) : hex(source.parentSpanId(), 8));
        span.put("name", source.name());
        span.put("kind", source.kind() == ObsKind.MODEL ? 3 : otelKind(source.kind()));
        span.put("startTimeUnixNano", nanos(source.startedAt()));
        span.put("endTimeUnixNano", nanos(source.endedAt() == null ? Instant.now() : source.endedAt()));
        ArrayNode attrs = span.putArray("attributes");
        attribute(attrs, "obs.kind", source.kind().name().toLowerCase(Locale.ROOT));
        attribute(attrs, "obs.step", source.step());
        attribute(attrs, "obs.attempt", source.attempt());
        attribute(attrs, "obs.sample_rate", source.sampleRate());
        attribute(attrs, "gen_ai.system", source.provider());
        attribute(attrs, "gen_ai.request.model", source.model());
        attribute(attrs, "gen_ai.usage.input_tokens", source.tokensIn());
        attribute(attrs, "gen_ai.usage.output_tokens", source.tokensOut());
        attribute(attrs, "gen_ai.usage.cache_read_tokens", source.tokensCacheRead());
        attribute(attrs, "gen_ai.usage.cache_write_tokens", source.tokensCacheWrite());
        attribute(attrs, "gen_ai.cost_usd", source.costUsd());
        for (Map.Entry<String, Object> e : source.attributes().entrySet()) {
            attribute(attrs, e.getKey(), e.getValue());
        }
        status(span, source.status(), source.errorCode());
    }

    private static int otelKind(ObsKind kind) {
        return switch (kind) {
            case TOOL, MCP, HTTP, DB -> 3;
            default -> 1;
        };
    }

    private static void status(ObjectNode span, ObsStatus status, String message) {
        ObjectNode node = span.putObject("status");
        if (status == ObsStatus.ERROR) {
            node.put("code", 2);
            if (message != null && !message.isBlank()) {
                node.put("message", message);
            }
        } else if (status == ObsStatus.OK) {
            node.put("code", 1);
        } else {
            node.put("code", 0);
        }
    }

    private static void attribute(ArrayNode attrs, String key, Object value) {
        if (value == null) {
            return;
        }
        ObjectNode attr = attrs.addObject();
        attr.put("key", key);
        ObjectNode v = attr.putObject("value");
        if (value instanceof Boolean b) {
            v.put("boolValue", b);
        } else if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            v.put("intValue", String.valueOf(((Number) value).longValue()));
        } else if (value instanceof Number n) {
            v.put("doubleValue", n.doubleValue());
        } else {
            v.put("stringValue", String.valueOf(value));
        }
    }

    private static String nanos(Instant instant) {
        return Long.toString(instant.getEpochSecond() * 1_000_000_000L + instant.getNano());
    }

    private static String hex(String value, int bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String safe(String first, String fallback) {
        return first == null || first.isBlank() ? fallback : first;
    }
}
