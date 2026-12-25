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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Scope review: a JSON answer with a new title / description, a "no change" answer, or a failure to retry. */
class ScopeChangePlannerTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private final Requirement r = new Requirement("r1", "p1", RequirementSource.BUILTIN, "7", "给 API 加上限流",
            "## 目标\n所有接口都加上限流", null, RequirementStatus.DOING, null, null, RequirementPriority.HIGH, true,
            RequirementOrigin.MANUAL, "alice", "alice", null, List.of(), NOW, NOW);

    private final ModelCall call = mock(ModelCall.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final ModelRouter router = mock(ModelRouter.class);

    private ScopeChangePlanner planner() {
        when(router.chatModels()).thenReturn(List.of("chat-model"));
        ScopeChangePlanner planner = new ScopeChangePlanner(call, settings);
        planner.setRouter(router);
        return planner;
    }

    @Test
    void aNewScopeComesBackWithItsReason() {
        when(call.ask(eq("chat-model"), anyString(), anyLong(), any(UsageContext.class))).thenReturn("""
                {"change": true, "title": "先给读接口限流", "description": "## 目标\\n只给读接口加限流。",
                 "reason": "任务因范围太大失败，先做一部分"}
                """);

        ScopeChangePlanner.Draft draft = planner().draft(r, List.of("「加上限流」失败：改动范围过大"));

        assertThat(draft.change()).isTrue();
        assertThat(draft.title()).isEqualTo("先给读接口限流");
        assertThat(draft.description()).contains("只给读接口加限流");
        assertThat(draft.reason()).contains("范围太大");
        verify(call).ask(eq("chat-model"), contains("改动范围过大"), anyLong(), any(UsageContext.class));
    }

    @Test
    void noChangeKeepsTheTitleAndDescriptionEmpty() {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("{\"change\": false, \"reason\": \"权限问题\"}");
        ScopeChangePlanner.Draft draft = planner().draft(r, List.of());
        assertThat(draft.change()).isFalse();
        assertThat(draft.description()).isNull();
        assertThat(draft.reason()).contains("权限");
    }

    @Test
    void anUnusableAnswerOrAMissingDescriptionIsAFailure() {
        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("不改");
        assertThatThrownBy(() -> planner().draft(r, List.of())).isInstanceOf(IllegalStateException.class);

        when(call.ask(anyString(), anyString(), anyLong(), any())).thenReturn("{\"change\": true, \"title\": \"x\"}");
        assertThatThrownBy(() -> planner().draft(r, List.of())).hasMessageContaining("新的说明");
    }

    @Test
    void withoutARouterTheConfiguredDefaultModelIsUsed() {
        when(settings.agentDefaultModel()).thenReturn("default-model");
        when(call.ask(eq("default-model"), anyString(), anyLong(), any())).thenReturn("{\"change\": false}");
        ScopeChangePlanner planner = new ScopeChangePlanner(call, settings);
        assertThat(planner.draft(r, List.of()).change()).isFalse();
    }
}
