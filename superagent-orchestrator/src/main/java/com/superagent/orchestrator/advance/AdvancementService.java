package com.superagent.orchestrator.advance;

import com.superagent.api.advancement.AdvancementRunDto;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.orchestrator.ProxyConfirmService;
import org.springframework.stereotype.Service;

import java.util.List;

/** What advancement did for a person, and the one switch that stops it for them. */
@Service
public class AdvancementService {

    private final AdvancementStore store;
    private final ProxyConfirmService rules;

    public AdvancementService(AdvancementStore store, ProxyConfirmService rules) {
        this.store = store;
        this.rules = rules;
    }

    /** The owner's advancement records, newest first (about 200 at most). */
    public List<AdvancementRunDto> runs(String owner, int limit) {
        return store.runs(owner, Math.max(1, Math.min(limit, 200))).stream().map(AdvancementService::toDto).toList();
    }

    /**
     * Stops automated advancement for this person everywhere: proxy confirmation is turned off for their global rule
     * and for every project rule they have. They can turn it back on in the same place; nothing already done is undone.
     */
    public com.superagent.api.proxyconfirm.ProxyConfirmDtos.RuleDto stopAll(String owner) {
        return rules.stopAll(owner);
    }

    private static AdvancementRunDto toDto(AdvancementRun r) {
        return new AdvancementRunDto(r.id(), r.type() == null ? null : r.type().name(), r.refId(), r.owner(),
                r.waitKind() == null ? null : r.waitKind().name(),
                r.action() == null ? null : r.action().name(), r.reason(), r.detail(), r.at());
    }
}
