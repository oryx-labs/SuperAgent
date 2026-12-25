package com.superagent.orchestrator.advance;

import com.superagent.core.provider.ModelRouter;
import com.superagent.core.requirement.Requirement;
import com.superagent.core.requirement.RequirementOrigin;
import com.superagent.core.requirement.RequirementPriority;
import com.superagent.core.requirement.RequirementSource;
import com.superagent.core.requirement.RequirementStatus;
import com.superagent.core.usage.UsageContext;
import com.superagent.platform.provider.ModelCall;
import com.superagent.platform.settings.SettingsService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The split plan: a JSON task list with dependencies on earlier tasks, clamped and safe on bad answers. */
class TaskSplitPlannerTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private final Requirement r = new Requirement("r1", "p1", RequirementSource.BUILTIN, "7", "做登录页",
            "支持手机号登录，并补上登录审计", null, RequirementStatus.TODO, null, null, RequirementPriority.HIGH,
            true, RequirementOrigin.MANUAL, "alice", "alice", null, List.of(), NOW, NOW);

    private final ModelCall call = mock(ModelCall.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final ModelRouter router = mock(ModelRouter.class);

    private TaskSplitPlanner planner() {
        when(router.chatModels()).thenReturn(List.of("chat-model"));
        TaskSplitPlanner planner = new TaskSplitPlanner(call, settings);
        planner.setRouter(router);
        return planner;
    }

    @Test
    void aPlanComesBackWithEarlierDependenciesOnlyAndAtMostThreeTasks() {
        when(call.ask(eq("chat-model"), anyString(), anyLong(), any(UsageContext.class))).thenReturn("""
                [{"title":"设计登录流程","brief":"写清流程和接口","depends_on":[]},
                 {"title":"实现登录","brief":"实现手机号登录","depends_on":[0, 2]},
                 {"title":"补审计","brief":"记录登录事件","depends_on":[0, 1]},
                 {"title":"多余的第四项","brief":"不要"}]
                """);

        List<TaskSplitPlanner.PlannedTask> plan = planner().plan(r);

        assertThat(plan).extracting(TaskSplitPlanner.PlannedTask::title).containsExactly("设计登录流程", "实现登录", "补审计");
        assertThat(plan.get(0).dependsOn()).isEmpty();
        assertThat(plan.get(1).dependsOn()).as("the forward reference is dropped").containsExactly(0);
        assertThat(plan.get(2).dependsOn()).containsExactly(0, 1);
        verify(call).ask(eq("chat-model"), org.mockito.ArgumentMatchers.contains("支持手机号登录，并补上登录审计"),
                anyLong(), any(UsageContext.class));
    }

    @Test
    void aBadAnswerOrAFailedCallLeavesNoPlan() {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("我觉得拆两个任务比较好");
        assertThat(planner().plan(r)).isEmpty();

        when(call.ask(anyString(), anyString(), anyLong(), any())).thenThrow(new IllegalStateException("down"));
        assertThat(planner().plan(r)).isEmpty();

        assertThat(TaskSplitPlanner.parse("{\"title\":\"x\"}")).isEmpty();
        assertThat(TaskSplitPlanner.parse("[{\"brief\":\"没有标题\"}]")).isEmpty();
    }

    @Test
    void withoutARouterTheConfiguredDefaultModelIsUsed() {
        when(settings.agentDefaultModel()).thenReturn("default-model");
        when(call.ask(eq("default-model"), anyString(), anyLong(), any())).thenReturn("[{\"title\":\"一个任务\",\"brief\":\"做完\"}]");
        TaskSplitPlanner planner = new TaskSplitPlanner(call, settings);

        assertThat(planner.plan(r)).extracting(TaskSplitPlanner.PlannedTask::title).containsExactly("一个任务");
    }
}
