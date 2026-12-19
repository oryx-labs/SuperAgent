package com.superagent.observability;

import com.superagent.core.net.EgressGuard;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pushes each company's recent traces, as OTLP JSON, to the collector that company configured — only its own traces,
 * only to its own endpoint. Off for a company until its admin turns it on.
 */
@Component
public class ObsOtelPusher {

    private static final Logger log = LoggerFactory.getLogger(ObsOtelPusher.class);

    private final ObsOtelExporter exporter;
    private final ObsProperties props;
    private final ObsSettingsService settings;
    private final CompanyStore companies;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final Map<String, Instant> lastPush = new ConcurrentHashMap<>();

    public ObsOtelPusher(ObsOtelExporter exporter, ObsProperties props, ObsSettingsService settings,
                         CompanyStore companies) {
        this.exporter = exporter;
        this.props = props;
        this.settings = settings;
        this.companies = companies;
    }


    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    @Scheduled(fixedDelayString = "${superagent.observability.otlp-push-interval-ms:60000}")
    public void push() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:obs-otel-push", Duration.ofMinutes(5), this::pushOnce);
    }

    private void pushOnce() {
        if (!props.isEnabled()) {
            return;
        }
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), () -> pushCompany(company.id()));
            } catch (RuntimeException e) {
                log.warn("OTLP push for company {} failed: {}", company.id(), e.getMessage());
            }
        }
    }

    private void pushCompany(String companyId) {
        ObsCompanySettings s = settings.current();
        if (!s.pushes()) {
            return;
        }
        // The address is checked on every push: its DNS answer may have changed since it was saved.
        URI endpoint = EgressGuard.PUBLIC_ONLY.check(s.otlpEndpoint());
        Instant to = Instant.now();
        Instant from = lastPush.getOrDefault(companyId, to.minus(Duration.ofMinutes(10))).minusSeconds(30);
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(exporter.export(from, to, 2_000)));
        s.otlpHeaders().forEach(request::header);
        try {
            HttpResponse<Void> response = http.send(request.build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                lastPush.put(companyId, to);
            } else {
                log.warn("OTLP push for company {} returned {}", companyId, response.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException e) {
            log.warn("OTLP push for company {} failed: {}", companyId, e.getMessage());
        }
    }
}
