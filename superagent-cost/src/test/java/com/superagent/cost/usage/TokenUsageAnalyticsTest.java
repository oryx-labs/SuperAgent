package com.superagent.cost.usage;

import com.superagent.api.usage.UsageDtos;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.core.task.TaskStore;
import com.superagent.core.usage.UsageGroup;
import com.superagent.core.usage.UsageRecord;
import com.superagent.core.usage.UsageStore;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.cost.ModelPriceService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The aggregate reads add up the same way wherever they group from, and the same as the detail rows. */
class TokenUsageAnalyticsTest {

    private final List<UsageRecord> rows = new ArrayList<>();
    private final UsageStore store = new UsageStore() {
        @Override public void save(UsageRecord r) { rows.add(r); }
        @Override public UsageRecord latestChatTurn(String sessionId) { return null; }
        @Override public List<UsageRecord> forTask(String taskId) { return List.of(); }
        @Override public List<UsageRecord> between(String user, Instant from, Instant to) {
            return rows.stream().filter(r -> user == null || user.equals(r.user()))
                    .filter(r -> !r.at().isBefore(from) && r.at().isBefore(to)).toList();
        }
    };
    private final ModelPriceService prices = mock(ModelPriceService.class);
    private final AgentStore agentStore = mock(AgentStore.class);
    private final UserStore userStore = mock(UserStore.class);
    private final TaskStore tasks = mock(TaskStore.class);
    private final TokenUsageService service = new TokenUsageService(store, prices, agentStore, userStore, tasks);

    @Test
    void totalsAgreeAcrossPeopleAgentsModelsAndDetail() {
        Instant t = Instant.parse("2026-12-20T10:00:00Z");
        rows.add(new UsageRecord("u1", t, "ada", "chat", "ag1", null, "s1", "claude", "m1", 1000, 0, 0, 0, 100, 0, 1000,
                0.5, null, "msg1", null, null, 0, 0, 0, null));
        rows.add(new UsageRecord("u2", t.plusSeconds(10), "bob", "task", "ag2", "t1", "s2", "claude", "m2", 2000, 0, 0, 0,
                200, 0, 2000, 1.25, null, null, "p1", "develop", 0, 0, 0, null));
        rows.add(new UsageRecord("u3", t.plusSeconds(20), "ada", "task", "ag2", "t1", "s2", "claude", "m2", 500, 0, 0, 0,
                50, 0, 500, 0.25, null, null, "p1", "review", 0, 0, 0, null));
        // A gateway settlement of a run whose CLI row is also present: read once (gateway row under GATEWAY_PRIMARY).
        rows.add(new UsageRecord("u4", t.plusSeconds(30), "ada", "gateway", "ag1", null, "s1", "claude", "m1", 100, 0, 0,
                0, 10, 0, 100, 0.05, null, "msg2", null, null, 0, 0, 0, null, "run-9"));
        when(agentStore.list()).thenReturn(List.of(
                new Agent("ag1", "助手", null, null, null, null, AgentStatus.ACTIVE, "ada", AgentKind.STANDARD, t, t),
                new Agent("ag2", "SuperAgent", null, null, null, null, AgentStatus.ACTIVE, "bob", AgentKind.SUPER, t, t)));
        when(userStore.listUsers()).thenReturn(List.of(
                new User("ada", "ada", "Ada", java.util.Set.of("USER"), true, null, null, null, UserSource.LOCAL, t, t),
                new User("bob", "bob", "Bob", java.util.Set.of("USER"), true, null, null, null, UserSource.LOCAL, t, t)));
        when(tasks.findTask("t1")).thenReturn(Optional.empty());
        when(tasks.listTasks()).thenReturn(List.of());

        Instant from = t.minusSeconds(60);
        Instant to = t.plusSeconds(120);
        ZoneOffset zone = ZoneOffset.UTC;
        UsageDtos.Overview overview = service.overview(from, to, zone, UsageDtos.Filter.NONE);
        double total = overview.total().costUsd();
        assertThat(total).isCloseTo(2.0, within(1e-9)); // the gateway row is not read in LEGACY

        UsageDtos.AnalyticsPeople people = service.peopleAnalytics(from, to, zone, "user", UsageDtos.Filter.NONE);
        double peopleTotal = people.items().stream().mapToDouble(p -> p.costUsd() == null ? 0 : p.costUsd()).sum();
        assertThat(peopleTotal).isCloseTo(total, within(1e-9));

        UsageDtos.AnalyticsAgents agents = service.agentsAnalytics(from, to, zone, UsageDtos.Filter.NONE);
        double agentsTotal = agents.agents().stream().mapToDouble(a -> a.costUsd() == null ? 0 : a.costUsd()).sum();
        assertThat(agentsTotal).isCloseTo(total, within(1e-9));
        assertThat(agents.agents()).anySatisfy(a -> {
            assertThat(a.name()).isEqualTo("SuperAgent");
            assertThat(a.kind()).isEqualTo("superagent");
            assertThat(a.costUsd()).isCloseTo(1.5, within(1e-9));
        });

        UsageDtos.AnalyticsModels models = service.modelsAnalytics(from, to, zone, UsageDtos.Filter.NONE);
        double modelTotal = models.items().stream().mapToDouble(m -> m.costUsd() == null ? 0 : m.costUsd()).sum();
        assertThat(modelTotal).isCloseTo(total, within(1e-9));

        UsageDtos.RowPage detail = service.detail(from, to, zone, UsageDtos.Filter.NONE, 1, 50);
        assertThat(detail.total()).isEqualTo(3);
        assertThat(detail.costUsd()).isCloseTo(total, within(1e-9));

    }

    /** GATEWAY_PRIMARY reads the settled run from its gateway row, never both rows. */
    @Test
    void gatewayPrimaryCountsASettledRunOnce() {
        Instant t = Instant.parse("2026-12-20T10:00:00Z");
        rows.add(new UsageRecord("u1", t, "ada", "chat", "ag1", null, "s1", "claude", "m1", 100, 0, 0, 0, 10, 0, 100,
                0.5, null, "msg1", null, null, 0, 0, 0, null, "run-9"));
        rows.add(new UsageRecord("u2", t.plusSeconds(1), "ada", "gateway", "ag1", null, "s1", "claude", "m1", 100, 0, 0, 0,
                10, 0, 100, 0.4, null, "msg1", null, null, 0, 0, 0, null, "run-9"));
        when(agentStore.list()).thenReturn(List.of());
        when(userStore.listUsers()).thenReturn(List.of(new User("ada", "ada", "Ada", java.util.Set.of("USER"), true, null, null, null, UserSource.LOCAL, t, t)));
        when(tasks.listTasks()).thenReturn(List.of());

        service.setGatewayReportForTest(() -> GatewayReportMode.GATEWAY_PRIMARY);
        UsageDtos.Overview o = service.overview(t.minusSeconds(60), t.plusSeconds(60), ZoneOffset.UTC,
                UsageDtos.Filter.NONE);
        assertThat(o.total().costUsd()).isCloseTo(0.4, within(1e-9));
        assertThat(o.reportMode()).isEqualTo("GATEWAY_PRIMARY");
        List<UsageDtos.Total> byUser = service.breakdown(t.minusSeconds(60), t.plusSeconds(60), ZoneOffset.UTC,
                UsageGroup.USER);
        assertThat(byUser).singleElement().satisfies(u -> {
            assertThat(u.key()).isEqualTo("ada");
            assertThat(u.costUsd()).isCloseTo(0.4, within(1e-9));
        });
    }
}
