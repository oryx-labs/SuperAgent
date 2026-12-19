package com.superagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.api.knowledge.DocSyncDto;
import com.superagent.api.knowledge.DocSyncSpacesDto;
import com.superagent.core.knowledge.DocSpaceSource;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Syncs selected external document spaces into the built-in knowledge base, so searches answer locally instead of
 * calling the platform on every query. Each space is pulled incrementally: a document whose change marker equals the
 * last synced one is not read again; documents gone from the space are removed from the index. A failing space backs
 * off (5 minutes, doubling, at most 6 hours) and the rest of the spaces still sync. Only the spaces an administrator
 * picked are ever asked.
 */
@Service
public class ExternalDocSync {

    private static final Logger log = LoggerFactory.getLogger(ExternalDocSync.class);
    static final String CONFIG = "knowledge.doc-sync";
    static final String STATE = "knowledge.doc-sync.state";
    /** Where synced documents live in the built-in index. */
    static final String SOURCE_TYPE = "document";
    static final Duration BASE_BACKOFF = Duration.ofMinutes(5);
    static final Duration MAX_BACKOFF = Duration.ofHours(6);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final SystemSettingStore settings;
    private final KnowledgeIndex index;
    private final CompanyStore companies;
    private final List<DocSpaceSource> sources;

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    public ExternalDocSync(SystemSettingStore settings, KnowledgeIndex index, CompanyStore companies,
                           List<DocSpaceSource> sources) {
        this.settings = settings;
        this.index = index;
        this.companies = companies;
        this.sources = sources;
    }

    /** A sync target as stored: which source, which space of it, and whose authorisation reads it. */
    record Target(String source, String space, String name, String owner) {
        String key() {
            return source + "|" + space;
        }
    }

    private record DocState(String marker, String title) {
    }

    public List<DocSyncDto.Source> sources() {
        return sources.stream().map(s -> new DocSyncDto.Source(s.id(), s.label())).toList();
    }

    /** The spaces each source shows this person; one source failing does not hide the others. */
    public List<DocSyncSpacesDto> spaces(String owner) {
        List<DocSyncSpacesDto> out = new ArrayList<>();
        for (DocSpaceSource source : sources) {
            try {
                List<DocSyncSpacesDto.Space> spaces = source.spaces(owner).stream()
                        .map(s -> new DocSyncSpacesDto.Space(s.id(), s.name())).toList();
                out.add(new DocSyncSpacesDto(source.id(), source.label(), spaces, null));
            } catch (Exception e) {
                out.add(new DocSyncSpacesDto(source.id(), source.label(), List.of(), message(e)));
            }
        }
        return out;
    }

    public DocSyncDto current() {
        List<Target> targets = readTargets();
        ObjectNode state = readState();
        Map<String, String> labels = new LinkedHashMap<>();
        sources.forEach(s -> labels.put(s.id(), s.label()));
        List<DocSyncDto.TargetView> views = targets.stream().map(t -> {
            JsonNode st = state.path(t.key());
            return new DocSyncDto.TargetView(t.source(), labels.getOrDefault(t.source(), t.source()), t.space(),
                    t.name(), st.path("docs").size(), st.path("failures").asInt(0),
                    st.hasNonNull("lastSyncAt") ? st.path("lastSyncAt").asLong() : null,
                    st.hasNonNull("nextAt") ? st.path("nextAt").asLong() : null,
                    st.path("lastError").asText(null));
        }).toList();
        return new DocSyncDto(sources(), views);
    }

    /** Replaces the selection: later runs ask only these spaces. Spaces dropped lose their synced documents. */
    public DocSyncDto save(List<DocSyncDto.TargetInput> inputs, String owner) {
        Set<String> known = new LinkedHashSet<>();
        sources.forEach(s -> known.add(s.id()));
        List<Target> previous = readTargets();
        List<Target> next = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        for (DocSyncDto.TargetInput input : inputs == null ? List.<DocSyncDto.TargetInput>of() : inputs) {
            if (input == null) {
                continue;
            }
            String source = clean(input.source());
            String space = clean(input.space());
            String name = clean(input.name());
            if (!known.contains(source)) {
                throw new IllegalArgumentException("未知的同步来源：" + source);
            }
            if (name.isBlank()) {
                name = space.isBlank() ? "默认空间" : space;
            }
            Target t = new Target(source, space, name, owner);
            if (keys.add(t.key())) {
                next.add(t);
            }
        }
        Set<String> nextKeys = new LinkedHashSet<>();
        next.forEach(t -> nextKeys.add(t.key()));
        ObjectNode state = readState();
        for (Target old : previous) {
            if (nextKeys.contains(old.key())) {
                continue;
            }
            removeSynced(state, old); // the space was dropped: its documents leave the index too
        }
        writeState(state);
        writeTargets(next);
        return current();
    }

    /** Runs one pass for the current company right now (the admin pressed "sync now"). */
    public DocSyncDto runNow() {
        onePass();
        return current();
    }

    @Scheduled(fixedDelayString = "${superagent.knowledge.doc-sync-ms:600000}",
            initialDelayString = "${superagent.knowledge.doc-sync-initial-ms:180000}")
    public void run() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:external-doc-sync", Duration.ofMinutes(10), this::runOnce);
    }

    private void runOnce() {
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::onePass);
            } catch (RuntimeException e) {
                log.warn("company {}: external document sync failed: {}", company.id(), e.getMessage());
            }
        }
    }

    /** One pass for the current company: every due target, one at a time; failures back off per space. */
    void onePass() {
        List<Target> targets = readTargets();
        if (targets.isEmpty()) {
            return;
        }
        Map<String, DocSpaceSource> byId = new LinkedHashMap<>();
        sources.forEach(s -> byId.put(s.id(), s));
        ObjectNode state = readState();
        Instant now = Instant.now();
        for (Target target : targets) {
            DocSpaceSource source = byId.get(target.source());
            if (source == null) {
                continue;
            }
            ObjectNode st = objectAt(state, target.key());
            long nextAt = st.path("nextAt").asLong(0);
            if (nextAt > now.toEpochMilli()) {
                continue; // backing off after a failure
            }
            try {
                syncOne(source, target, st, now);
                st.put("failures", 0);
                st.remove("nextAt");
                st.put("lastSyncAt", now.toEpochMilli());
                st.remove("lastError");
            } catch (Exception e) {
                int failures = st.path("failures").asInt(0) + 1;
                st.put("failures", failures);
                st.put("nextAt", now.toEpochMilli() + backoffMs(failures));
                st.put("lastError", message(e));
                log.warn("external document sync of {}/{} failed ({}): {}", target.source(), target.space(),
                        failures, message(e));
            }
        }
        writeState(state);
    }

    private void syncOne(DocSpaceSource source, Target target, ObjectNode st, Instant now) throws IOException {
        List<DocSpaceSource.DocEntry> docs = source.list(target.owner(), target.space());
        Map<String, DocState> known = new LinkedHashMap<>();
        JsonNode knownNode = st.path("docs");
        knownNode.fields().forEachRemaining(e -> known.put(e.getKey(), new DocState(
                e.getValue().path("marker").asText(null), e.getValue().path("title").asText(null))));
        Set<String> seen = new LinkedHashSet<>();
        for (DocSpaceSource.DocEntry doc : docs) {
            seen.add(doc.id());
            DocState prev = known.get(doc.id());
            if (prev != null && Objects.equals(prev.marker(), doc.marker())
                    && Objects.equals(prev.title(), doc.title())) {
                continue; // unchanged since the last sync: not read again
            }
            String text = source.read(target.owner(), target.space(), doc);
            index.changed(SOURCE_TYPE, ref(target, doc.id()), doc.title(), text, null, null, null,
                    doc.updatedAt() == null ? now : doc.updatedAt());
        }
        for (Iterator<String> it = known.keySet().iterator(); it.hasNext(); ) {
            String id = it.next();
            if (!seen.contains(id)) {
                index.removed(SOURCE_TYPE, ref(target, id));
                it.remove();
            }
        }
        ObjectNode docsNode = JSON.createObjectNode();
        for (DocSpaceSource.DocEntry doc : docs) {
            ObjectNode one = docsNode.putObject(doc.id());
            if (doc.marker() != null) {
                one.put("marker", doc.marker());
            }
            if (doc.title() != null) {
                one.put("title", doc.title());
            }
        }
        st.set("docs", docsNode);
    }

    /** Removes a dropped space's documents from the index and its state. */
    private void removeSynced(ObjectNode state, Target target) {
        JsonNode docs = state.path(target.key()).path("docs");
        docs.fieldNames().forEachRemaining(id -> index.removed(SOURCE_TYPE, ref(target, id)));
        state.remove(target.key());
    }

    private static String ref(Target target, String docId) {
        return target.source() + ":" + docId;
    }

    static long backoffMs(int failures) {
        long delay = BASE_BACKOFF.toMillis() << Math.min(Math.max(failures - 1, 0), 16);
        return Math.min(MAX_BACKOFF.toMillis(), delay);
    }

    private static String message(Exception e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String clean(String s) {
        return s == null ? "" : s.strip();
    }

    private static ObjectNode objectAt(ObjectNode root, String key) {
        JsonNode node = root.get(key);
        if (node instanceof ObjectNode object) {
            return object;
        }
        ObjectNode fresh = JSON.createObjectNode();
        root.set(key, fresh);
        return fresh;
    }

    private List<Target> readTargets() {
        String raw = settings.all().get(CONFIG);
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            List<Target> out = new ArrayList<>();
            for (JsonNode n : JSON.readTree(raw).path("targets")) {
                String source = n.path("source").asText("");
                if (!source.isBlank()) {
                    out.add(new Target(source, n.path("space").asText(""), n.path("name").asText(""),
                            n.path("owner").asText("")));
                }
            }
            return out;
        } catch (Exception e) {
            log.warn("knowledge doc-sync setting is not valid JSON: {}", e.getMessage());
            return List.of();
        }
    }

    private void writeTargets(List<Target> targets) {
        try {
            ObjectNode root = JSON.createObjectNode();
            ArrayNode arr = root.putArray("targets");
            for (Target t : targets) {
                arr.addObject().put("source", t.source()).put("space", t.space()).put("name", t.name())
                        .put("owner", t.owner());
            }
            settings.put(CONFIG, JSON.writeValueAsString(root));
        } catch (Exception e) {
            throw new IllegalStateException("cannot save the document sync selection", e);
        }
    }

    private ObjectNode readState() {
        String raw = settings.all().get(STATE);
        if (raw == null || raw.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            JsonNode node = JSON.readTree(raw);
            return node.isObject() ? (ObjectNode) node : JSON.createObjectNode();
        } catch (Exception e) {
            return JSON.createObjectNode();
        }
    }

    private void writeState(ObjectNode state) {
        try {
            settings.put(STATE, JSON.writeValueAsString(state));
        } catch (Exception e) {
            throw new IllegalStateException("cannot save the document sync state", e);
        }
    }
}
