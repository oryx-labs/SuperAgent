package com.superagent.orchestrator.advance;

import com.superagent.api.advancement.AdvancementRunDto;
import com.superagent.api.proxyconfirm.ProxyConfirmDtos;
import com.superagent.core.advancement.AdvanceAction;
import com.superagent.core.advancement.AdvancementRun;
import com.superagent.core.advancement.AdvancementStore;
import com.superagent.core.advancement.WaitKind;
import com.superagent.core.advancement.WorkItem;
import com.superagent.core.advancement.WorkItemType;
import com.superagent.orchestrator.ProxyConfirmService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The advancement record the person reads, and the switch that stops automated advancement for them. */
class AdvancementServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-05T02:00:00Z");

    private final List<AdvancementRun> rows = new ArrayList<>();

    private final AdvancementStore store = new AdvancementStore() {
        @Override public Optional<WorkItem> find(WorkItemType type, String refId) { return Optional.empty(); }
        @Override public void save(WorkItem item) { }
        @Override public boolean claim(WorkItemType type, String refId, Instant now, Instant until) { return true; }
        @Override public void release(WorkItemType type, String refId) { }
        @Override public void log(AdvancementRun run) { rows.add(run); }
        @Override public List<AdvancementRun> runs(String owner, int limit) {
            return rows.stream().filter(r -> owner == null || owner.equals(r.owner())).limit(limit).toList();
        }
        @Override public int actedSince(String owner, Instant since) { return 0; }
    };

    @Test
    void theOwnerSeesTheirAdvancementRecords() {
        rows.add(new AdvancementRun("r1", WorkItemType.TASK, "t1", "ada", WaitKind.QUESTION, AdvanceAction.ANSWER,
                "从资料里代答", "依据：任务说明", NOW));
        AdvancementService service = new AdvancementService(store, mock(ProxyConfirmService.class));

        List<AdvancementRunDto> list = service.runs("ada", 10);

        assertThat(list).hasSize(1);
        AdvancementRunDto dto = list.get(0);
        assertThat(dto.type()).isEqualTo("TASK");
        assertThat(dto.waitKind()).isEqualTo("QUESTION");
        assertThat(dto.action()).isEqualTo("ANSWER");
        assertThat(dto.reason()).isEqualTo("从资料里代答");
        assertThat(dto.refId()).isEqualTo("t1");
    }

    @Test
    void anotherPersonsRecordsAreNotShown() {
        rows.add(new AdvancementRun("r1", WorkItemType.TASK, "t1", "bob", WaitKind.QUESTION, AdvanceAction.ANSWER,
                "别人的", null, NOW));
        AdvancementService service = new AdvancementService(store, mock(ProxyConfirmService.class));

        assertThat(service.runs("ada", 10)).isEmpty();
    }

    @Test
    void stopAllTurnsProxyConfirmationOff() {
        ProxyConfirmService rules = mock(ProxyConfirmService.class);
        when(rules.stopAll("ada")).thenReturn(new ProxyConfirmDtos.RuleDto("", false, false, List.of()));
        AdvancementService service = new AdvancementService(store, rules);

        ProxyConfirmDtos.RuleDto rule = service.stopAll("ada");

        assertThat(rule.enabled()).isFalse();
        verify(rules).stopAll("ada");
    }
}
