package com.superagent.platform.provider;

import com.superagent.core.provider.ModelProvider;
import com.superagent.core.provider.ModelProviderStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.apikey.ApiKeyService;
import com.superagent.platform.tenant.CompanyService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Background refresh of managed provider status. Two cadences: the cheap local probe
 * (installed / version / auth) every {@code local-interval-seconds} (default 3s), and
 * the network work — latest published version and the model list — every
 * {@code latest-interval-seconds} (default 1h); the detail page can also refresh the
 * model list on demand. A third cadence, {@code infer-interval-seconds} (default 1h),
 * sends every listed model one real "你好" and records ok / error per model, since a
 * listed model isn't necessarily one this account can run.
 */
@Component
public class ProviderStatusChecker {

    private static final Logger log = LoggerFactory.getLogger(ProviderStatusChecker.class);

    private final ModelProviderStore store;
    private final ProviderService service;
    private final boolean enabled;
    private final long localSeconds;
    private final long latestSeconds;
    private final long inferSeconds;
    private final long credentialSeconds;
    private final CredentialService credentials;
    private final ApiKeyService apiKeys;
    // One thread per cadence: the network refresh and the inference sweep (both slow) must not stall the
    // 3s local probe. ProviderService serializes the row writes, so the cadences can't clobber each other.
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(3, r -> {
        Thread t = new Thread(r, "provider-checker");
        t.setDaemon(true);
        return t;
    });

    private final CompanyService companies;

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }
    private final java.util.Set<String> localCodexReady = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ProviderStatusChecker(CompanyService companies,
            ModelProviderStore store,
            ProviderService service,
            @Value("${superagent.provider.checker.enabled:true}") boolean enabled,
            @Value("${superagent.provider.checker.local-interval-seconds:3}") long localSeconds,
            @Value("${superagent.provider.checker.latest-interval-seconds:3600}") long latestSeconds,
            @Value("${superagent.provider.checker.infer-interval-seconds:3600}") long inferSeconds,
            @Value("${superagent.provider.checker.credential-interval-seconds:600}") long credentialSeconds,
            CredentialService credentials, ApiKeyService apiKeys) {
        this.companies = companies;
        this.store = store;
        this.service = service;
        this.enabled = enabled;
        this.localSeconds = Math.max(1, localSeconds);
        this.latestSeconds = Math.max(60, latestSeconds);
        this.inferSeconds = Math.max(60, inferSeconds);
        this.credentialSeconds = Math.max(60, credentialSeconds);
        this.credentials = credentials;
        this.apiKeys = apiKeys;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!enabled) {
            return;
        }
        scheduler.scheduleWithFixedDelay(() -> companies.forEach(this::refreshLocal), 0, localSeconds, TimeUnit.SECONDS);
        // No sweep at startup: model and key state is kept in the database; the cadences below refresh it on schedule.
        // The embedded Worker connects after the server is ready. Keep retrying until the login can be checked,
        // then refresh once per company; don't repeat paid model checks every polling interval.
        scheduler.scheduleWithFixedDelay(() -> companies.forEach(this::refreshLocalCodexOnce),
                0, 30, TimeUnit.SECONDS);
        // The network and paid checks write shared rows: one node does them (the local probe is each node's own).
        scheduler.scheduleWithFixedDelay(() -> com.superagent.cluster.ClusterJobs.run(cluster, "job:provider-latest",
                java.time.Duration.ofSeconds(latestSeconds * 3), () -> companies.forEach(this::refreshLatest)),
                latestSeconds, latestSeconds, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(() -> com.superagent.cluster.ClusterJobs.run(cluster, "job:provider-inference",
                java.time.Duration.ofSeconds(inferSeconds * 3), () -> companies.forEach(this::refreshInference)),
                inferSeconds, inferSeconds, TimeUnit.SECONDS);
        // Every key in the pools, failing ones included: a recovered higher-priority key takes over again.
        scheduler.scheduleWithFixedDelay(() -> com.superagent.cluster.ClusterJobs.run(cluster, "job:provider-credentials",
                java.time.Duration.ofSeconds(credentialSeconds * 3), () -> companies.forEach(this::checkCredentials)),
                60, credentialSeconds, TimeUnit.SECONDS);
        log.info("provider checker started (local={}s, latest={}s, infer={}s)", localSeconds, latestSeconds, inferSeconds);
    }

    void refreshLocalCodexOnce() {
        String company = TenantContext.require();
        if (localCodexReady.contains(company)) return;
        try {
            if (service.refreshLocalLoginWhenReady()) localCodexReady.add(company);
        } catch (RuntimeException e) {
            log.warn("local Codex startup refresh failed for company {}; will retry: {}", company, e.getMessage());
        }
    }

    private void refreshLocal() {
        for (ModelProvider p : store.list()) { // one CLI's failure mustn't leave the others stale
            if (!p.enabled()) {
                continue;
            }
            try {
                service.refreshLocal(p);
            } catch (RuntimeException e) {
                log.warn("provider {} local refresh failed (will retry): {}", p.providerKey(), e.getMessage());
            }
        }
    }

    private void refreshLatest() {
        for (ModelProvider p : store.list()) {
            if (!p.enabled()) {
                continue;
            }
            try {
                service.refreshLocal(p);
                service.refreshModels(p);
            } catch (RuntimeException e) {
                log.warn("provider {} network refresh failed (will retry): {}", p.providerKey(), e.getMessage());
            }
        }
    }

    /** After a sweep that couldn't reach a CLI's service: try again this soon rather than at the next hourly one. */
    private static final long RETRY_UNREACHABLE_SECONDS = 300;
    /** Companies with a retry scheduled: one company's unreachable CLI says nothing about another's keys. */
    private final java.util.Set<String> retryPending = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void refreshInference() {
        boolean reached = true;
        for (ModelProvider p : store.list()) {
            if (!p.enabled()) continue;
            try {
                reached &= service.refreshInference(p);
            } catch (CredentialService.NoCompanyKeyException e) {
                // A key may disappear while a sweep is running; there is nothing to retry for this CLI.
                log.debug("provider {} has no credential for model checks", p.providerKey());
            } catch (RuntimeException e) {
                log.warn("provider {} inference check failed: {}", p.providerKey(), e.getMessage());
            }
        }
        String company = TenantContext.require();
        if (!reached && retryPending.add(company)) {
            log.info("provider inference check will retry in {}s", RETRY_UNREACHABLE_SECONDS);
            scheduler.schedule(TenantContext.wrap(() -> {
                retryPending.remove(company);
                refreshInference();
            }), RETRY_UNREACHABLE_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void checkCredentials() {
        try {
            apiKeys.checkAll();
        } catch (RuntimeException e) {
            log.warn("API key check failed (will retry)", e);
        }
        try {
            credentials.checkAll();
        } catch (RuntimeException e) {
            log.warn("legacy credential check failed (will retry)", e); // the stack: a bare message is often null
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
    }
}
