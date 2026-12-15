package com.superagent.orchestrator.advance;

import com.superagent.core.advancement.AdvanceCandidate;
import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.advancement.WorkItem;
import com.superagent.core.advancement.WorkItemAdvancer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Moves the other kinds of work items on while their owner is away: to-dos, personal event clusters and requirements.
 * This first version only nudges — the module that owns an item says what is waiting and writes the notice; the loop
 * takes the lease, keeps one record per item and one entry per action, so a nudge happens once per wait, not per pass.
 * Anything that changes what the person owns (creating tasks, finishing a to-do, changing scope) stays with them.
 */
@Service
public class UserItemAdvancer {

    private static final Logger log = LoggerFactory.getLogger(UserItemAdvancer.class);

    static final Duration LEASE = Duration.ofMinutes(5);

    private final List<WorkItemAdvancer> providers;
    private final AdvancementStore store;
    private final int perTick;

    public UserItemAdvancer(List<WorkItemAdvancer> providers, AdvancementStore store,
                            @Value("${superagent.advancement.per-tick:5}") int perTick) {
        this.providers = providers;
        this.store = store;
        this.perTick = Math.max(1, perTick);
    }

    /** One pass over the current company's other work items. */
    public void tick(Instant now) {
        int acted = 0;
        for (WorkItemAdvancer provider : providers) {
            List<AdvanceCandidate> candidates;
            try {
                candidates = provider.waiting();
            } catch (RuntimeException e) {
                log.warn("reading {} items failed (will retry): {}", provider.type(), e.getMessage(), e);
                continue;
            }
            for (AdvanceCandidate c : candidates) {
                if (acted >= perTick) {
                    return; // the rest on the next pass
                }
                WorkItem item = track(c, now);
                if (item == null || !store.claim(c.type(), c.refId(), now, now.plus(LEASE))) {
                    continue;
                }
                try {
                    if (provider.remind(c, c.reason())) {
                        store.save(item.acted(AdvanceAction.REMIND, c.reason(), now));
                        store.log(new AdvancementRun(UUID.randomUUID().toString(), c.type(), c.refId(), c.owner(),
                                c.kind(), AdvanceAction.REMIND, c.reason(), null, now));
                        acted++;
                    }
                } catch (RuntimeException e) {
                    log.warn("reminding {} {} failed (will retry)", c.type(), c.refId(), e);
                } finally {
                    store.release(c.type(), c.refId());
                }
            }
        }
    }

    /** The item for this wait, saved; null when this wait was already nudged. */
    private WorkItem track(AdvanceCandidate c, Instant now) {
        WorkItem item = store.find(c.type(), c.refId()).orElse(null);
        if (item == null) {
            item = WorkItem.open(c.type(), c.refId(), c.owner(), c.projectId(), c.kind(), c.waitKey(), now);
            store.save(item);
            return item;
        }
        if (!c.waitKey().equals(item.questionId())) {
            item = item.asking(c.kind(), c.waitKey(), now);
            store.save(item);
            return item;
        }
        return WorkItem.OPEN.equals(item.state()) ? item : null;
    }
}
