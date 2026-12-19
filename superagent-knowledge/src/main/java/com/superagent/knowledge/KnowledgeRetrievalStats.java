package com.superagent.knowledge;

import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How knowledge searches went, per day: how many ran and how many found anything. It is the recall half of the
 * knowledge pool's bill — the cost half is the query embedding already recorded as usage — so the two can be read
 * side by side: a cheap search that never finds anything is not a saving.
 *
 * <p>Counters are kept in memory and written every few minutes: a search is frequent, and a settings row per search
 * would cost more than it explains.
 */
@Service
public class KnowledgeRetrievalStats {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRetrievalStats.class);
    static final String PREFIX = "knowledge.retrieval.";
    /** Days kept; older rows are dropped on write. */
    static final int KEEP_DAYS = 90;

    private final SystemSettingStore store;
    private final CompanyStore companies;
    /** company|day → [searches, found, hits] */
    private final Map<String, long[]> buffer = new ConcurrentHashMap<>();

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    public KnowledgeRetrievalStats(SystemSettingStore store, CompanyStore companies) {
        this.store = store;
        this.companies = companies;
    }

    /** One search and what it returned. */
    public void record(int hits) {
        String company;
        try {
            company = TenantContext.require();
        } catch (RuntimeException e) {
            return; // no company (a background run without one): nothing to book it to
        }
        long[] n = buffer.computeIfAbsent(company + "|" + LocalDate.now(ZoneOffset.UTC), k -> new long[3]);
        synchronized (n) {
            n[0]++;
            n[2] += hits;
            if (hits > 0) {
                n[1]++;
            }
        }
    }

    /** Writes the counters gathered so far; a failure leaves them for the next round. */
    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    public void flush() {
        for (var e : new ArrayList<>(buffer.entrySet())) {
            String[] parts = e.getKey().split("\\|", 2);
            if (parts.length != 2) {
                continue;
            }
            long[] n = e.getValue();
            long[] snapshot;
            synchronized (n) {
                snapshot = n.clone();
                n[0] = 0;
                n[1] = 0;
                n[2] = 0;
            }
            try {
                TenantContext.run(parts[0], () -> {
                    String key = PREFIX + parts[1];
                    long[] before = parse(store.all().get(key));
                    store.put(key, (before[0] + snapshot[0]) + "," + (before[1] + snapshot[1]) + ","
                            + (before[2] + snapshot[2]));
                });
            } catch (RuntimeException ex) {
                log.warn("could not keep knowledge retrieval stats for {}: {}", parts[0], ex.getMessage());
                synchronized (n) {
                    n[0] += snapshot[0];
                    n[1] += snapshot[1];
                    n[2] += snapshot[2];
                }
            }
        }
        com.superagent.cluster.ClusterJobs.run(cluster, "job:knowledge-retrieval-prune", this::pruneAll);
    }

    /** One day's searches, how many found anything, their hit rate and the hits returned. */
    public record Day(LocalDate day, long searches, long found, long hits) {
        public double hitRate() {
            return searches == 0 ? 0 : (double) found / searches;
        }
    }

    /** The newest {@code days} days with data, newest first; this company's only. */
    public List<Day> days(int days) {
        int keep = Math.max(1, Math.min(days, KEEP_DAYS));
        List<Day> out = new ArrayList<>();
        store.all().forEach((key, value) -> {
            if (!key.startsWith(PREFIX)) {
                return;
            }
            try {
                LocalDate day = LocalDate.parse(key.substring(PREFIX.length()));
                long[] n = parse(value);
                out.add(new Day(day, n[0], n[1], n[2]));
            } catch (RuntimeException e) {
                log.warn("skipping malformed knowledge retrieval row {}: {}", key, e.getMessage());
            }
        });
        out.sort((a, b) -> b.day().compareTo(a.day()));
        return out.size() > keep ? out.subList(0, keep) : out;
    }

    /** Drops rows older than the window, company by company: settings need a company context to be read or cleared. */
    private void pruneAll() {
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::prune);
            } catch (RuntimeException e) {
                log.warn("company {}: could not prune knowledge retrieval rows: {}", company.id(), e.getMessage());
            }
        }
    }

    private void prune() {
        String today = LocalDate.now(ZoneOffset.UTC).toString();
        String cutoff = LocalDate.now(ZoneOffset.UTC).minusDays(KEEP_DAYS).toString();
        store.all().keySet().stream().filter(k -> k.startsWith(PREFIX))
                .map(k -> k.substring(PREFIX.length()))
                .filter(d -> d.compareTo(cutoff) < 0 && d.compareTo(today) <= 0)
                .forEach(d -> store.put(PREFIX + d, null));
    }

    private static long[] parse(String value) {
        long[] n = new long[3];
        if (value == null || value.isBlank()) {
            return n;
        }
        String[] parts = value.split(",", -1);
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            try {
                n[i] = Long.parseLong(parts[i].trim());
            } catch (NumberFormatException e) {
                n[i] = 0;
            }
        }
        return n;
    }
}
