package com.superagent.event.cluster;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.InboxEvent;
import com.superagent.core.inbox.InboxSettings;
import com.superagent.core.settings.SystemSettingStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A message from a conversation nobody has seen yet may belong to something already being worked on: the same
 * project, customer, order or person named in another conversation. It joins that cluster when they share a named
 * thing — a quoted name, an @mention, an English term or an identifier — inside a recent window. Deterministic on
 * purpose: the shared term is written into the decision, so a wrong merge is explainable and can be split by hand.
 */
@Service
public class ClusterMerger {

    /** 「…」 “…” "…" — people and teams name things in quotes far more often than any other way. */
    private static final Pattern QUOTED = Pattern.compile("[「“\"]([^」”\"]{2,30})[」”\"]");
    /** @name — a person someone addressed in either conversation. */
    private static final Pattern MENTION = Pattern.compile("@([\\p{L}\\p{N}_-]{2,30})");
    /** English terms and identifiers: Order-4821, ACME, v2.3. */
    private static final Pattern ASCII = Pattern.compile("[A-Za-z][A-Za-z0-9._-]{2,}");
    private static final Set<String> STOP = Set.of("http", "https", "www", "com", "the", "and", "for", "with",
            "you", "this", "that", "have", "will", "from", "are", "was", "not", "but", "our", "your");
    private static final int CANDIDATES = 200;

    private final EventClusterStore clusters;
    private final ObjectProvider<SystemSettingStore> settings;

    public ClusterMerger(EventClusterStore clusters, ObjectProvider<SystemSettingStore> settings) {
        this.clusters = clusters;
        this.settings = settings;
    }

    /** The cluster this message belongs to by what it names, with the shared terms that say why. */
    public record Match(EventCluster cluster, Set<String> shared) {
    }

    public Optional<Match> target(InboxEvent e, Instant at) {
        SystemSettingStore store = settings.getIfAvailable();
        Map<String, String> all = store == null ? Map.of() : store.all();
        if (!InboxSettings.semanticMerge(all)) {
            return Optional.empty();
        }
        Set<String> terms = terms(e.text());
        if (terms.isEmpty()) {
            return Optional.empty();
        }
        Instant since = at.minus(Duration.ofDays(InboxSettings.mergeWindowDays(all)));
        boolean project = e.projectId() != null && !e.projectId().isBlank();
        List<EventCluster> candidates = project
                ? clusters.byProject(e.projectId(), CANDIDATES)
                : clusters.byOwner(e.owner(), CANDIDATES);
        Match best = null;
        int bestShared = 0;
        for (EventCluster c : candidates) {
            if (c.state() == EventCluster.State.DONE || c.state() == EventCluster.State.ARCHIVED) {
                continue;
            }
            if (c.lastActivityAt() == null || c.lastActivityAt().isBefore(since)) {
                continue;
            }
            Set<String> theirs = terms((c.title() == null ? "" : c.title()) + " "
                    + (c.summary() == null ? "" : c.summary()));
            Set<String> shared = new LinkedHashSet<>(terms);
            shared.retainAll(theirs);
            if (shared.isEmpty()) {
                continue;
            }
            if (shared.size() > bestShared || (shared.size() == bestShared && moreRecent(c, best))) {
                best = new Match(c, shared);
                bestShared = shared.size();
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean moreRecent(EventCluster candidate, Match best) {
        return best == null || candidate.lastActivityAt().isAfter(best.cluster().lastActivityAt());
    }

    /** The named things in a text: quoted names, @mentions, English terms and identifiers, lower-cased. */
    static Set<String> terms(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Map<String, String> found = new LinkedHashMap<>();
        String body = text.replaceAll("(?i)https?://\\S+", " "); // a link is not the thing it points at
        collect(QUOTED, body, found, false);
        collect(MENTION, body, found, false);
        collect(ASCII, body, found, true);
        return new LinkedHashSet<>(found.values());
    }

    private static void collect(Pattern pattern, String text, Map<String, String> found, boolean stoplist) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String term = (m.groupCount() >= 1 ? m.group(1) : m.group()).strip();
            if (term.length() < 2) {
                continue;
            }
            String key = term.toLowerCase(Locale.ROOT);
            if (stoplist && STOP.contains(key)) {
                continue;
            }
            found.putIfAbsent(key, key);
        }
    }
}
