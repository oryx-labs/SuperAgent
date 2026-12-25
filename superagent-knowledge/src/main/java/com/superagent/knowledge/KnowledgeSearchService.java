package com.superagent.knowledge;

import com.superagent.core.knowledge.KnowledgeAdapter;
import com.superagent.core.knowledge.KnowledgeAuthRequiredException;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeBaseKind;
import com.superagent.core.knowledge.KnowledgeBaseStore;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeSearch;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.knowledge.KnowledgeSearchResult;
import com.superagent.core.knowledge.KnowledgeSelection;
import com.superagent.core.project.ProjectAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one search: every enabled base, unless the Agent / project is narrowed to a set or the caller names a subset
 * (inside the narrowing). The built-in base is searched locally, MCP bases and code adapters live with the caller's
 * own authorisation;
 * a base that cannot be queried is reported, never silently replaced by another one.
 */
@Service
public class KnowledgeSearchService implements KnowledgeSearch {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSearchService.class);

    private final KnowledgeBaseStore bases;
    private final BuiltinKnowledgeSearcher builtin;
    private final McpKnowledgeClient mcp;
    private final KnowledgeCredentialService credentials;
    private final KnowledgeAdapters adapters;
    private ProjectAccess projects; // optional: resolves an Agent's project for the project narrowing
    private KnowledgeRetrievalStats retrieval; // optional: keeps how often a search found anything
    private KnowledgeSearchSettings settings; // optional: caps hits and snippet length; defaults when absent
    private KnowledgeReranker reranker; // optional: reorders the merged hits when the company turns rerank on

    @Autowired(required = false)
    void setReranker(KnowledgeReranker reranker) {
        this.reranker = reranker;
    }

    @Autowired(required = false)
    void setRetrievalStats(KnowledgeRetrievalStats retrieval) {
        this.retrieval = retrieval;
    }

    @Autowired(required = false)
    void setSearchSettings(KnowledgeSearchSettings settings) {
        this.settings = settings;
    }

    public KnowledgeSearchService(KnowledgeBaseStore bases, BuiltinKnowledgeSearcher builtin, McpKnowledgeClient mcp,
                                  KnowledgeCredentialService credentials, KnowledgeAdapters adapters) {
        this.bases = bases;
        this.builtin = builtin;
        this.mcp = mcp;
        this.credentials = credentials;
        this.adapters = adapters;
    }

    @Autowired(required = false)
    void setProjects(ProjectAccess projects) {
        this.projects = projects;
    }

    // Who may use which knowledge base: the company's permissions, on top of the base's own rules.
    private KnowledgeBasePermissions access = new KnowledgeBasePermissions();

    @Autowired(required = false)
    void setAccess(KnowledgeBasePermissions access) {
        this.access = access;
    }

    @Override
    public KnowledgeSearchResult search(KnowledgeSearchQuery query) {
        KnowledgeSearchSettings.Settings limits = settings == null ? KnowledgeSearchSettings.DEFAULTS : settings.current();
        int cappedLimit = Math.min(query.limit(), limits.maxHits());
        if (cappedLimit != query.limit()) {
            query = new KnowledgeSearchQuery(query.query(), query.bases(), query.types(), query.owner(),
                    query.agentId(), query.projectId(), cappedLimit, query.ownMemory());
        }
        query = inItsProject(query);
        List<KnowledgeBase> all = bases();
        List<String> narrowed = query.ownMemory() ? List.of() : narrowing(query);
        List<String> wanted;
        if (!query.bases().isEmpty()) {
            wanted = query.bases();
        } else if (!narrowed.isEmpty()) {
            wanted = narrowed;
        } else {
            wanted = all.stream().filter(KnowledgeBase::enabled).map(KnowledgeBase::id).toList();
        }

        List<KnowledgeHit> hits = new ArrayList<>();
        List<String> queried = new ArrayList<>();
        List<KnowledgeSearchResult.Unavailable> unavailable = new ArrayList<>();

        for (String id : wanted) {
            KnowledgeBase base = all.stream().filter(b -> b.id().equals(id)).findFirst().orElse(null);
            if (!narrowed.isEmpty() && !narrowed.contains(id)) {
                // The owner narrowed this Agent / project; a run cannot widen it by naming another base.
                unavailable.add(new KnowledgeSearchResult.Unavailable(id, "not_selected"));
            } else if (base == null || !access.permits(query.owner(), base.id(), KnowledgeBasePermissions.VIEW)) {
                unavailable.add(new KnowledgeSearchResult.Unavailable(id, "not_found"));
            } else if (!base.enabled()) {
                unavailable.add(new KnowledgeSearchResult.Unavailable(id, "disabled"));
            } else if (base.kind() == KnowledgeBaseKind.BUILTIN) {
                hits.addAll(ranked(builtin.search(query)));
                queried.add(id);
            } else {
                // MCP or a code adapter, queried live. Checked before the call: a base this person has not
                // authorised is never queried with someone else's credential; it is reported as needing it instead.
                KnowledgeAdapter adapter = base.kind() == KnowledgeBaseKind.ADAPTER ? adapters.of(base).orElse(null) : null;
                if (base.kind() == KnowledgeBaseKind.ADAPTER && adapter == null) {
                    unavailable.add(new KnowledgeSearchResult.Unavailable(id, "adapter_missing"));
                    continue;
                }
                if (!credentials.canSearch(query.owner(), base)) {
                    unavailable.add(new KnowledgeSearchResult.Unavailable(id, "needs_auth"));
                    continue;
                }
                try {
                    hits.addAll(ranked(adapter == null ? mcp.search(base, query)
                            : adapter.search(base, query, credentials.credential(base, query.owner()).orElse(null))));
                    queried.add(id);
                } catch (KnowledgeAuthRequiredException e) {
                    unavailable.add(new KnowledgeSearchResult.Unavailable(id, "needs_auth"));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    unavailable.add(new KnowledgeSearchResult.Unavailable(id, "error"));
                } catch (Exception e) {
                    log.warn("knowledge base {} failed: {}", id, e.getMessage());
                    unavailable.add(new KnowledgeSearchResult.Unavailable(id, "error"));
                }
            }
        }

        Map<String, KnowledgeHit> best = new LinkedHashMap<>();
        for (KnowledgeHit hit : hits) {
            best.merge(hit.ref(), hit, (a, b) -> a.score() >= b.score() ? a : b);
        }
        Map<String, List<KnowledgeHit>> bySource = new LinkedHashMap<>();
        for (KnowledgeHit hit : best.values()) {
            bySource.computeIfAbsent(sourceKey(hit), k -> new ArrayList<>()).add(hit);
        }
        List<KnowledgeHit> merged = bySource.values().stream()
                .map(KnowledgeSearchService::fold)
                .sorted(Comparator.comparingDouble(KnowledgeHit::score).reversed())
                .toList();
        List<KnowledgeHit> ordered = merged;
        if (limits.rerank() && reranker != null && merged.size() > 1) {
            int pool = Math.min(merged.size(), Math.max(query.limit() * 3, query.limit()));
            List<KnowledgeHit> top = reranker.rerank(query.query(), new ArrayList<>(merged.subList(0, pool)));
            List<KnowledgeHit> next = new ArrayList<>(top);
            next.addAll(merged.subList(pool, merged.size()));
            ordered = next;
        }
        List<KnowledgeHit> finalHits = ordered.stream()
                .limit(query.limit())
                .map(h -> truncate(h, limits.snippetChars()))
                .toList();
        if (retrieval != null) {
            retrieval.record(finalHits.size());
        }
        return new KnowledgeSearchResult(finalHits, queried, unavailable);
    }

    /** Snippets kept per source: the best one, plus one more from the same source. */
    private static final int SNIPPETS_PER_SOURCE = 2;

    /** One source's hits into one: its best match leads, up to one more snippet of it rides along. */
    private static KnowledgeHit fold(List<KnowledgeHit> group) {
        if (group.size() == 1) {
            return group.get(0);
        }
        List<KnowledgeHit> sorted = new ArrayList<>(group);
        sorted.sort(Comparator.comparingDouble(KnowledgeHit::score).reversed());
        KnowledgeHit lead = sorted.get(0);
        List<KnowledgeHit.Segment> more = sorted.stream().skip(1).limit(SNIPPETS_PER_SOURCE - 1)
                .map(h -> new KnowledgeHit.Segment(h.ref(), h.locator(), h.snippet()))
                .toList();
        return lead.withMore(more);
    }

    /** What makes two hits one source: the base, its type, and the source's own id (else its ref without the part). */
    private static String sourceKey(KnowledgeHit h) {
        if (h.sourceId() != null && !h.sourceId().isBlank()) {
            return h.base() + "|" + h.type() + "|" + h.sourceId();
        }
        String ref = h.ref() == null ? "" : h.ref();
        return h.base() + "|" + h.type() + "|" + ref.replaceAll("#\\d+$", "");
    }

    /** No snippet (the hit's or a folded one's) may be longer than the configured cap; the tail is cut with an ellipsis. */
    private static KnowledgeHit truncate(KnowledgeHit h, int maxChars) {
        String snippet = h.snippet() == null ? "" : h.snippet();
        List<KnowledgeHit.Segment> more = h.more().stream().map(m -> {
            String t = m.snippet() == null ? "" : m.snippet();
            return t.length() <= maxChars ? m
                    : new KnowledgeHit.Segment(m.ref(), m.locator(), t.substring(0, Math.max(0, maxChars - 1)) + "…");
        }).toList();
        if (snippet.length() <= maxChars && more.equals(h.more())) {
            return h;
        }
        String cut = snippet.length() <= maxChars ? snippet
                : snippet.substring(0, Math.max(0, maxChars - 1)) + "…";
        return new KnowledgeHit(h.base(), h.baseName(), h.type(), h.ref(), h.title(), h.locator(), cut, h.url(),
                h.updatedAt(), h.score(), h.sourceId(), more);
    }

    /** The Agent's own narrowing wins; otherwise its project's (or the queried project's); empty = no narrowing. */
    /**
     * A search made with an agent is a search in that agent's project, when whoever searches is a member of it: the
     * project's memory and its files (colleagues' too) are theirs to find. Nothing changes outside a project.
     */
    private KnowledgeSearchQuery inItsProject(KnowledgeSearchQuery query) {
        if (projects == null || query.ownMemory() || query.projectId() != null || query.agentId() == null) {
            return query;
        }
        String project = projects.projectOfAgent(query.agentId()).orElse(null);
        if (project == null || !projects.member(project, query.owner())) {
            return query;
        }
        return new KnowledgeSearchQuery(query.query(), query.bases(), query.types(), query.owner(), query.agentId(),
                project, query.limit(), false);
    }

    private List<String> narrowing(KnowledgeSearchQuery query) {
        if (query.agentId() != null) {
            List<String> agent = bases.selection(KnowledgeSelection.AGENT, query.agentId());
            if (!agent.isEmpty()) {
                return agent;
            }
        }
        String project = query.projectId();
        if (project == null && query.agentId() != null && projects != null) {
            project = projects.projectOfAgent(query.agentId()).orElse(null);
        }
        return project == null ? List.of() : bases.selection(KnowledgeSelection.PROJECT, project);
    }

    /** Rank-based scores so the merge is RRF-like: each base's first hit counts most, whatever its own scale is. */
    private static List<KnowledgeHit> ranked(List<KnowledgeHit> hits) {
        List<KnowledgeHit> out = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            KnowledgeHit h = hits.get(i);
            out.add(new KnowledgeHit(h.base(), h.baseName(), h.type(), h.ref(), h.title(), h.locator(),
                    h.snippet(), h.url(), h.updatedAt(), 1.0 / (60 + i), h.sourceId(), h.more()));
        }
        return out;
    }

    private List<KnowledgeBase> bases() {
        List<KnowledgeBase> all = bases.list();
        if (all.stream().noneMatch(b -> b.kind() == KnowledgeBaseKind.BUILTIN)) {
            bases.save(KnowledgeBase.builtin(Instant.now()));
            all = bases.list();
        }
        return all;
    }
}
