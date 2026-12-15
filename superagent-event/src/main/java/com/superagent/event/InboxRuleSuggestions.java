package com.superagent.event;

import com.superagent.api.inbox.RuleSuggestionDto;
import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import com.superagent.core.inbox.InboxEventStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Suggestions made from what a person corrected: when the same source keeps being marked as noise, propose blocking
 * it. It only suggests — an administrator still decides in the inbox settings.
 */
@Service
public class InboxRuleSuggestions {

    static final int CLUSTERS = 300;
    private static final Duration WINDOW = Duration.ofDays(30);
    private static final int THRESHOLD = 3;

    private final EventClusterStore clusters;
    private final EventDecisionStore decisions;
    private final EventLinkStore links;
    private final InboxEventStore events;
    private Supplier<Instant> clock = Instant::now;

    public InboxRuleSuggestions(EventClusterStore clusters, EventDecisionStore decisions, EventLinkStore links,
                                InboxEventStore events) {
        this.clusters = clusters;
        this.decisions = decisions;
        this.links = links;
        this.events = events;
    }

    void useClock(Supplier<Instant> clock) {
        this.clock = clock;
    }

    /** Rules worth considering for this person, most evidence first. */
    public List<RuleSuggestionDto> list(String owner) {
        Instant since = clock.get().minus(WINDOW);
        Map<String, Integer> noiseBySource = new LinkedHashMap<>();
        for (EventCluster cluster : clusters.byOwner(owner, CLUSTERS)) {
            long noise = decisions.byCluster(cluster.id(), 200).stream()
                    .filter(d -> EventDecision.BY_HUMAN.equals(d.by()) && "noise".equals(d.action()))
                    .filter(d -> d.createdAt() == null || !d.createdAt().isBefore(since))
                    .count();
            if (noise == 0) {
                continue;
            }
            String source = sourceOf(cluster);
            if (source != null) {
                noiseBySource.merge(source, (int) noise, Integer::sum);
            }
        }
        List<RuleSuggestionDto> out = new ArrayList<>();
        noiseBySource.forEach((source, count) -> {
            if (count >= THRESHOLD) {
                out.add(new RuleSuggestionDto("source", source, count,
                        "「" + com.superagent.core.inbox.EventSource.label(source) + "」近 30 天被标为噪音 "
                                + count + " 次，可以考虑加入屏蔽来源"));
            }
        });
        out.sort((a, b) -> Integer.compare(b.count(), a.count()));
        return out;
    }

    /** The source of the cluster's latest message, or null when its messages are gone. */
    private String sourceOf(EventCluster cluster) {
        List<String> messages = links.targets(cluster.id(), "message");
        for (int i = messages.size() - 1; i >= 0; i--) {
            var event = events.findEvent(messages.get(i));
            if (event.isPresent()) {
                return event.get().source();
            }
        }
        return null;
    }
}
