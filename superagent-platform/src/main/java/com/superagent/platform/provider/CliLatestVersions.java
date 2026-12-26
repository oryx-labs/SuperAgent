package com.superagent.platform.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.provider.ProviderCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * The latest published version of each managed CLI, from its npm package's {@code latest} tag, for the Worker list's
 * CLI drawer (the installed version beside it). Cached a while: the registry is a slow network call and the answer
 * changes often enough over ten minutes.
 */
@Component
public class CliLatestVersions {

    private static final Logger log = LoggerFactory.getLogger(CliLatestVersions.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final Duration TIMEOUT = Duration.ofSeconds(4);

    private final Function<String, Optional<String>> fetch;
    private final Map<String, String> packageOf; // cli → npm package (the catalogue's CLI names)
    private volatile Map<String, String> cached = Map.of();
    private volatile Instant at = Instant.EPOCH;

    public CliLatestVersions() {
        this(CliLatestVersions::published);
    }

    CliLatestVersions(Function<String, Optional<String>> fetch) {
        this.fetch = fetch;
        Map<String, String> pkgs = new LinkedHashMap<>();
        for (ProviderCatalog.Entry e : ProviderCatalog.all()) {
            if (e.cli() != null && e.npmPackage() != null) {
                pkgs.putIfAbsent(e.cli(), e.npmPackage());
            }
        }
        this.packageOf = Map.copyOf(pkgs);
    }

    /** CLI name → the latest version its npm package publishes; a CLI that couldn't be asked is left out. */
    public Map<String, String> latest() {
        if (at.plus(TTL).isAfter(Instant.now())) {
            return cached;
        }
        Map<String, String> out = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> jobs = packageOf.entrySet().stream().map(e -> CompletableFuture.runAsync(() ->
                fetch.apply(e.getValue()).ifPresent(v -> out.put(e.getKey(), v)))).toList();
        try {
            CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new)).get(TIMEOUT.toSeconds() + 2, TimeUnit.SECONDS);
        } catch (Exception ex) {
            log.debug("latest CLI versions lookup incomplete: {}", ex.toString());
        }
        Map<String, String> answer = Map.copyOf(out);
        if (!answer.isEmpty()) {
            cached = answer; // a failed round keeps the last good answer
        }
        at = Instant.now();
        return cached;
    }

    private static Optional<String> published(String npmPackage) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://registry.npmjs.org/" + npmPackage + "/latest"))
                    .timeout(TIMEOUT).header("Accept", "application/json").GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return Optional.empty();
            }
            JsonNode json = JSON.readTree(res.body());
            String version = json.path("version").asText("");
            return version.isBlank() ? Optional.empty() : Optional.of(version);
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
