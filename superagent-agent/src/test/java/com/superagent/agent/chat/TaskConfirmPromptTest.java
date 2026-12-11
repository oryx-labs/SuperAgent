package com.superagent.agent.chat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TaskConfirmPromptTest {

    /** A plugin's kind, as the chat offers it: its own table, what to do first, its name in the type row. */
    private static final com.superagent.plugin.api.TaskHarness DEMO = new com.superagent.plugin.api.TaskHarness() {
        @Override public String kind() { return "demo"; }
        @Override public String label() { return "演示"; }
        @Override public String description() { return "demo = 演示用的插件任务"; }
        @Override public String confirmTable() { return "任务类型是演示时：\n| 任务类型 | ✅ 已确定 | 演示 |\n%s| 依赖 | … | … |\n"; }
        @Override public String confirmGuide() { return "列演示任务的表格前先调用 demo_targets。\n"; }
        @Override public com.superagent.plugin.api.HarnessState start(com.superagent.core.task.Task t, String d) { return null; }
        @Override public void drive(com.superagent.plugin.api.HarnessRun run) { }
    };

    @Test
    void beforeCreatingATaskTheAgentLooksForWorkOnTheSameRepositoryAndSaysWhatItWaitsFor() {
        String rules = TaskConfirmPrompt.rules("create_task", "", java.util.List.of(DEMO));
        assertThat(rules).contains("list_tasks", "同一个代码仓库", "| 依赖 |", "after");
        assertThat(rules.split("\\| 依赖 \\|", -1)).hasSize(4); // a row in the general, the plugin's and the work type tables
        assertThat(rules).doesNotContain("%4$s");
    }

    @Test
    void theTypeIsChosenSpecialFirstThenAWorkTypeAndOnlyThenGeneral() {
        String rules = TaskConfirmPrompt.rules("create_task", "| 执行者 | … | … |", java.util.List.of(DEMO));
        assertThat(rules).contains("选任务类型按这个顺序", "demo = 演示用的插件任务 → 演示", "worktype_list", "都对不上，才用普通",
                "| 演示 / 工作：〈名字〉", "| 任务类型 | ✅ 已确定 | 演示 |\n| 执行者 | … | … |\n| 依赖 |", "demo_targets",
                "| 任务类型 | ✅ 已确定 | 工作：〈名字〉 |", "| 步骤 |");
        assertThat(TaskConfirmPrompt.rules("start_task", "", java.util.List.of(DEMO))).doesNotContain("demo_targets"); // its tool is a chat's
        assertThat(TaskConfirmPrompt.rules("create_task", "")).doesNotContain("演示").doesNotContain("编码").doesNotContain("字幕");
    }

    @Test
    void theAgentAsksBeforeItEvenListsATaskAndDoesNothingTheUserDidNotAskFor() {
        String rules = TaskConfirmPrompt.rules("create_task", "");
        assertThat(rules).contains("默认不开工", "都要用户明确让你做", "就当不做", "这件事适合建成任务异步去做");
        assertThat(rules).doesNotContain("不用先问要不要建");
        assertThat(TaskConfirmPrompt.turnCheck("create_task")).contains("没让你做就只回答", "问过没回应就当不做");
    }

    @Test
    void repliesStayShortWithoutLosingTheSubstance() {
        String rules = TaskConfirmPrompt.rules("create_task", "");
        assertThat(rules).contains("## 回复风格", "先给结论", "过程汇报", "不顺手带出没问的方案", "简短和清楚冲突时选清楚");
        assertThat(TaskConfirmPrompt.turnCheck("create_task")).contains("回复要短", "不为了短省掉");
    }

    @Test
    void theSuperAgentsChatChoosesWorkTypesTheSameWay() {
        assertThat(TaskConfirmPrompt.rules("start_task", "")).contains("worktype_list", "kind=worktype").doesNotContain("%6$s");
    }

}
