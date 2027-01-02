package com.superagent.plugin.coding;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What a retry tells the model: why it failed last time, and only what is new on a second go at a conflict. */
class CodingPromptsTest {

    private static CodingState state() {
        CodingState s = new CodingState();
        s.baseBranch = "main";
        s.verifyCommands = List.of("mvn -q test");
        s.spec = "## 目标\n加一个字段。\n## 验收标准\n1. 字段在\n## 验证命令\n```\nmvn -q test\n```";
        return s;
    }

    @Test
    void theDevelopPromptCarriesTheSpecsFileListAndTheEditingRules() {
        CodingState s = state();
        assertThat(CodingPrompts.develop(s)).doesNotContain("本任务要改的文件");

        s.spec += "\n\n## 实现思路\n- `a/B.java` — 加字段\n- `c/D.java` — 用它";
        String prompt = CodingPrompts.develop(s);
        assertThat(prompt).contains("## 本任务要改的文件", "`a/B.java` — 加字段", "`c/D.java` — 用它")
                .contains("Edit/Write", "sed -i", "grep -rn");
    }

    @Test
    void aRetryTellsTheDeveloperWhyTheStepFailedLastTime() {
        assertThat(CodingPrompts.develop(state(), null)).doesNotContain("上一次这一步没有跑完");

        String again = CodingPrompts.develop(state(), "开发 这一步：git add 失败：paths are ignored by .gitignore");
        assertThat(again).contains("上一次这一步没有跑完", "git add 失败", "不是代码写得不对");
    }

    @Test
    void aPlanThatOnlySaysItIsStillToBeDecidedIsNoPlan() {
        String placeholder = """
                ## 改动点
                - 待确定：消息中没有提供本次小改的功能描述或目标文件。

                ## 验收标准
                1. 待明确要修改的行为后确定。

                ## 验证命令
                待定位目标文件和相关测试后确定。
                """;
        assertThat(CodingPrompts.parseSpec(placeholder).usable()).isFalse();

        String real = """
                ## 改动点
                - A.java — 加字段

                ## 验收标准
                1. 字段在

                ## 验证命令
                mvn -q test
                """;
        assertThat(CodingPrompts.parseSpec(real).usable()).isTrue();
    }

    @Test
    void aRetryAsksOnlyForTheSectionsTheSpecWasMissing() {
        String both = CodingPrompts.specRetry(null);
        assertThat(both).contains("验收标准", "验证命令", "只输出缺的这几节");

        CodingPrompts.Spec onlyCommands = CodingPrompts.parseSpec("""
                ## 目标
                做点事。
                ## 验收标准
                1. 事情做了
                ## 验证命令
                """);
        assertThat(CodingPrompts.specRetry(onlyCommands)).doesNotContain("1. ……").contains("验证命令");
    }

    @Test
    void aSpecRetryCarriesTheTaskAndTheDraftItIsFixing() {
        CodingPrompts.Spec partial = CodingPrompts.parseSpec("""
                ## 目标
                加一个字段。
                ## 验收标准
                1. 字段在
                ## 验证命令
                """);
        String retry = CodingPrompts.specRetry("加字段", "字段加到 A 里", "需求原文", partial);
        assertThat(retry).contains("## 任务", "加字段", "字段加到 A 里", "需求原文", "上一次的输出", "加一个字段。",
                "## 验证命令");
    }

    @Test
    void aSpecWithoutAGoalIsNotUsable() {
        assertThat(CodingPrompts.parseSpec("""
                ## 验收标准
                1. 字段在
                ## 验证命令
                ```
                mvn -q test
                ```
                """).usable()).isFalse();
    }

    @Test
    void aRetryIsLayeredOntoTheFirstDraftInsteadOfReplacingItsSections() {
        String merged = CodingPrompts.mergeSpec("""
                ## 目标
                加一个字段。

                ## 验收标准
                1. 字段在
                """, """
                ## 验证命令
                ```
                mvn -q test
                ```
                """);
        CodingPrompts.Spec spec = CodingPrompts.parseSpec(merged);
        assertThat(spec.usable()).isTrue();
        assertThat(merged).contains("## 目标", "加一个字段", "## 验收标准", "## 验证命令", "mvn -q test");
    }

    @Test
    void aCommandLineKeepsTheCommandAndDropsTheExplanation() {
        assertThat(CodingPrompts.command("mvn -q test")).isEqualTo("mvn -q test");
        assertThat(CodingPrompts.command("`mvn -q test`")).isEqualTo("mvn -q test");
        // The agent's own words after the command are not part of it (task #110: they ran and always failed).
        assertThat(CodingPrompts.command("mvn -q test -DargLine=\"-Djava.io.tmpdir=$TMPDIR\"`（只影响临时目录）"))
                .isEqualTo("mvn -q test -DargLine=\"-Djava.io.tmpdir=$TMPDIR\"");
        assertThat(CodingPrompts.command("实现已提交在本地 `f9950948`，测试全部通过。")).isEmpty();
        // A command the explanation cut in half (an open quote) is left out rather than run broken.
        assertThat(CodingPrompts.command("mvn test -Dx=\"abc（说明）")).isEmpty();
        assertThat(CodingPrompts.commandNotRun(2)).isTrue();   // a shell that couldn't parse it
        assertThat(CodingPrompts.commandNotRun(127)).isTrue(); // a name it doesn't know
        assertThat(CodingPrompts.commandNotRun(1)).isFalse();  // a test that ran and failed
        // Commands an older task stored with its plan's prose run clean now (task #110).
        assertThat(CodingPrompts.commands(List.of("test -f t.txt", "test -f t.txt`（说明）", "实现已提交，全部通过。", "test -f t.txt")))
                .containsExactly("test -f t.txt");
    }

    @Test
    void verificationCommandsDoNotAbsorbExplanationsOrDeliveryText() {
        String malformed = """
                ## 验收标准
                1. 测试通过
                ## 验证命令
                mvn -q test`（临时目录的说明）

                实现已提交在本地 `f9950948`，测试通过。
                """;
        assertThat(CodingPrompts.parseSpec(malformed).commands()).containsExactly("mvn -q test");

        String fenced = """
                ## 验收标准
                1. 测试通过
                ## 验证命令
                ```sh
                mvn -q test
                ```
                实现已提交在本地 `f9950948`，测试通过。
                """;
        assertThat(CodingPrompts.parseSpec(fenced).commands()).containsExactly("mvn -q test");
    }

    @Test
    void verificationCommandsAcceptInlineCodeAndBlankSeparatedCommands() {
        String spec = """
                ## 验收标准
                1. 测试通过
                ## 验证命令
                `mvn -q test`

                - `mvn -q -pl superagent-plugins/coding test`

                mvn -q verify
                """;
        assertThat(CodingPrompts.parseSpec(spec).commands()).containsExactly(
                "mvn -q test", "mvn -q -pl superagent-plugins/coding test", "mvn -q verify");
    }

    @Test
    void theSpecPromptCarriesWhatTheTaskIsAndItsRequirement() {
        CodingState s = state();
        String prompt = CodingPrompts.spec("McpClient 支持 tools/call", "给 McpClient 加 callTool",
                "让平台能调用 MCP 工具\n\n在 McpClient 上加 callTool。", s, null);
        assertThat(prompt).contains("## 任务", "McpClient 支持 tools/call", "给 McpClient 加 callTool",
                "## 需求（需求空间里的原文）", "让平台能调用 MCP 工具", "直接按上面的格式把整份规格写在回复里",
                "不要调用 AskUserQuestion", "读多少看改动大小").doesNotContain("spec_submit", "15 次");
        assertThat(CodingPrompts.spec("t", "b", s, "只改名字"))
                .contains("用户看了上一版规格后的意见", "只改名字").doesNotContain("## 需求");
    }

    @Test
    void aSmallChangesTurnCarriesWhatTheTaskIsAndItsRequirement() {
        CodingState s = state();
        s.small = true;
        String prompt = CodingPrompts.developSmall(s, "McpClient 支持 tools/call", "给 McpClient 加 callTool",
                "让平台能调用 MCP 工具\n\n在 McpClient 上加 callTool。", null);
        assertThat(prompt).contains("## 任务", "McpClient 支持 tools/call", "给 McpClient 加 callTool",
                "## 需求（需求空间里的原文）", "在 McpClient 上加 callTool");
    }

    @Test
    void theReviewerFindsTheChangeInTheWorkspaceInsteadOfBeingHandedTheDiff() {
        CodingState s = state();
        s.baseSha = "abc1234";
        s.branch = "agent/5335823f";

        String stat = " src/A.java | 10 +++++-----\n 1 file changed, 5 insertions(+), 5 deletions(-)";
        String first = CodingPrompts.review("加一个字段", s, 1, List.of(), stat);

        assertThat(first).contains("git diff --stat abc1234..HEAD", "src/A.java", "agent/5335823f", "最多 2 个", "工具只有读")
                .doesNotContain("```diff"); // no patch is pasted in: a large one would be cut silently
        // A re-review starts from the commit that was reviewed last.
        assertThat(CodingPrompts.review("加一个字段", s, 2, List.of(), "def5678", stat))
                .contains("git diff --stat def5678..HEAD");

        // The change is handed over as a file to page through, read-only, and the reviewer may read several parts at once.
        String paged = CodingPrompts.review("加一个字段", s, 1, List.of(), null, stat, Workspace.REVIEW_DIFF, 2158);
        assertThat(paged).contains(Workspace.REVIEW_DIFF, "2158 行", "并行发 2–3 段读取", "不要跑 git", "最多 2 个")
                .doesNotContain("```diff");

        // A small change is judged from the diff alone: no source files at all, and a smaller budget with it.
        String small = CodingPrompts.review("加一个字段", s, 1, List.of(), null, stat, Workspace.REVIEW_DIFF, 12);
        assertThat(small).contains("这是小改动").doesNotContain("最多 3 个");
    }

    @Test
    void aReviewCutAtItsBudgetIsAskedForTheConclusionReadingOnlyTheChange() {
        String note = CodingPrompts.concludeNote(Workspace.REVIEW_DIFF);
        assertThat(note).contains(Workspace.REVIEW_DIFF, "用到了工具调用上限", "不要打开其他文件", "不要跑命令", "VERDICT");

        assertThat(CodingPrompts.concludeNote(null)).contains("改动清单和验收标准").doesNotContain(Workspace.REVIEW_DIFF);
    }

    @Test
    void onlyAnExplicitUnambiguousNaturalConclusionCanStandInForVerdict() {
        assertThat(CodingPrompts.hasVerdict("结论：全部标准达成，无必须修问题。" )).isTrue();
        assertThat(CodingPrompts.verdict("结论：全部标准达成，无必须修问题。" )).isEqualTo("PASS");
        assertThat(CodingPrompts.hasVerdict("大致没问题" )).isFalse();
        assertThat(CodingPrompts.verdict("结论：全部标准达成，无必须修问题。\nVERDICT: FAIL" )).isEqualTo("FAIL");
    }

    @Test
    void developContinuationCarriesBoundedTaskContextAndCurrentChanges() {
        String prompt = CodingPrompts.developConclude("标题", "a".repeat(12000), "规格", "M file.java", "进展");
        assertThat(prompt).contains("标题", "规格", "M file.java", "进展", "已截短");
        assertThat(prompt.length()).isLessThan(6000);
    }

    @Test
    void diagnosticsKeepRealTestErrorsBeforeNoisyWarnings() {
        String output = "[ERROR] FooTest.test:42 expected true\n  additional detail\n" + "warning\n".repeat(500);
        assertThat(Git.diagnostic(output, 300)).contains("FooTest.test:42", "additional detail");
        assertThat(Git.diagnostic("plain failure", 300)).isEqualTo("plain failure");
    }

    @org.junit.jupiter.api.Test
    void outcomeLineSaysPassedOrHowManyIssuesWereLeft() {
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.outcomeLine(0)).isEqualTo("结果：通过（验证和独立审查都通过）");
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.outcomeLine(2)).isEqualTo("结果：带问题交付，2 个审查问题经你确认不修");
    }

    @org.junit.jupiter.api.Test
    void aSpecClashIsAWholeLineMarker() {
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.specClash("说明\n`CONFLICT: SPEC`\n原因")).isTrue();
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.specClash("**conflict: spec**")).isTrue();
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.specClash("我没有遇到 CONFLICT: SPEC 的情况")).isFalse();
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.specClashMessage("两条矛盾。\nCONFLICT: SPEC\n推荐改标准。"))
                .contains("两条矛盾。", "推荐改标准。", "需要你决定").doesNotContain("CONFLICT: SPEC");
    }

    @org.junit.jupiter.api.Test
    void theFixPromptOffersTheSpecClashWayOut() {
        CodingState s = new CodingState();
        CodingState.Round round = new CodingState.Round(1, java.time.Instant.now(), false,
                java.util.List.of(new CodingState.Check("npm test", 1, 10, "1 failing")), null);
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.fix(s, round))
                .contains(CodingPrompts.SPEC_CLASH, "验收标准、测试和需求互相矛盾");
        // Repairing a failed re-check before delivery: no one could answer there, so the way out isn't offered.
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.fix(s, round, false)).doesNotContain(CodingPrompts.SPEC_CLASH);
    }

    @org.junit.jupiter.api.Test
    void theReviewAsksForChangesOutsideTheTask() {
        CodingState s = new CodingState();
        s.baseBranch = "main";
        org.assertj.core.api.Assertions.assertThat(CodingPrompts.review("加 c.txt", s, 1, java.util.List.of(), "1 file changed"))
                .contains("和这个任务无关的改动", "顺手重构", "改了无关的文件", "为了迁就实现改测试的期望值", "删测试或加跳过");
    }
}
