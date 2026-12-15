package com.superagent.web.observability;

import com.superagent.api.ApiPaths;
import com.superagent.observability.ObsOtelExporter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;

/** Read-only OTLP JSON for an administrator or an external APM pulling recent traces. */
@RestController
public class ObsExportController {

    private final ObsOtelExporter exporter;

    public ObsExportController(ObsOtelExporter exporter) {
        this.exporter = exporter;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(value = ApiPaths.OBSERVABILITY + "/export/otlp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> otlp(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "1000") int limit,
            org.springframework.security.core.Authentication auth) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(1)) : from;
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .body(exporter.exportFor(auth.getName(), start, end, limit));
    }
}
