package com.superagent.agent.memory;

import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.MessageRole;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AgentMemoryRulesTest {

    @Test
    void chatCarryOverIsBoundedAndPointsToFullHistory() {
        var history = List.of(new ChatMessage("long-message", "session", MessageRole.USER,
                "start" + "x".repeat(20000) + "latest", Instant.now()));
        assertThat(AgentMemoryRules.chatCarryOver(history, ZoneId.of("UTC"), 2000))
                .hasSizeLessThanOrEqualTo(2000).contains("start", "latest", "chat_history_read", "long-message");
        assertThat(AgentMemoryRules.chatCarryOver(history, ZoneId.of("UTC"), 0)).isEmpty();
        assertThat(AgentMemoryRules.carryOver(history, ZoneId.of("UTC"), 2000).length()).isGreaterThan(4000);
    }

    private static final Instant T0 = Instant.parse("2026-11-05T02:00:00Z");
    private static final Duration SETTLE = Duration.ofMinutes(2);
    private static final Duration IDLE = Duration.ofMinutes(30);

    private static List<ChatMessage> messages(int count, int lastMinute) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(i -> new ChatMessage("m" + i, "s", i % 2 == 0 ? MessageRole.USER : MessageRole.ASSISTANT,
                        "msg " + i, T0.plus(Duration.ofMinutes(lastMinute - (count - 1 - i)))))
                .toList();
    }

    @Test
    void distilsOnlySettledConversationsWithEnoughToSay() {
        List<ChatMessage> busy = messages(12, 0);
        assertThat(AgentMemoryRules.due(busy, T0.plus(Duration.ofMinutes(1)), 10, SETTLE, IDLE)).isFalse(); // still talking
        assertThat(AgentMemoryRules.due(busy, T0.plus(Duration.ofMinutes(3)), 10, SETTLE, IDLE)).isTrue();

        List<ChatMessage> few = messages(3, 0);
        assertThat(AgentMemoryRules.due(few, T0.plus(Duration.ofMinutes(5)), 10, SETTLE, IDLE)).isFalse();
        assertThat(AgentMemoryRules.due(few, T0.plus(Duration.ofMinutes(31)), 10, SETTLE, IDLE)).isTrue(); // gone idle
        assertThat(AgentMemoryRules.due(List.of(), T0.plus(Duration.ofDays(1)), 10, SETTLE, IDLE)).isFalse();
    }

    @Test
    void theModelChangesFactsOneOperationPerLine() {
        assertThat(AgentMemoryRules.parseOps("NONE")).isEmpty();
        assertThat(AgentMemoryRules.parseOps("  NONE。 ")).isEmpty();

        var ops = AgentMemoryRules.parseOps("""
                ```
                ADD|用户偏好|回答简短
                UPDATE|f1|项目理解|看板项目给 B 客户
                DELETE|f2
                """);
        assertThat(ops).extracting(AgentMemoryRules.Op::kind).containsExactly(
                AgentMemoryRules.Op.Kind.ADD, AgentMemoryRules.Op.Kind.UPDATE, AgentMemoryRules.Op.Kind.DELETE);
        assertThat(ops.get(0).category()).isEqualTo("用户偏好");
        assertThat(ops.get(0).text()).isEqualTo("回答简短");
        assertThat(ops.get(1).factId()).isEqualTo("f1");
        assertThat(ops.get(2).factId()).isEqualTo("f2");

        // Bullets are tolerated, a line without a verb is dropped, and nothing but chatter is off protocol.
        assertThat(AgentMemoryRules.parseOps("- ADD|踩过的坑|x")).hasSize(1);
        assertThat(AgentMemoryRules.parseOps("ADD|项目理解|y")).hasSize(1);
        // A chatty answer must never be taken for a change (the caller then retries later).
        assertThat(AgentMemoryRules.parseOps("抱歉，我无法完成这个请求。")).isNull();
        assertThat(AgentMemoryRules.parseOps("")).isNull();
    }

    @Test
    void thePromptListsFactsWithTheirIdsAndProtectsWhatAPersonWrote() {
        Instant now = Instant.parse("2026-11-05T02:00:00Z");
        var facts = List.of(
                new com.superagent.core.memory.MemoryFact("f1", com.superagent.core.memory.MemoryScope.AGENT, "a1",
                        "用户偏好", "回答用中文", com.superagent.core.memory.MemoryFact.Status.ACTIVE, null, 1.0,
                        true, "alice", null, now, now, null, 0),
                new com.superagent.core.memory.MemoryFact("f2", com.superagent.core.memory.MemoryScope.AGENT, "a1",
                        "项目理解", "看板项目给 A 客户", com.superagent.core.memory.MemoryFact.Status.ACTIVE, null, 0.7,
                        false, "model", null, now, now, null, 0));
        String prompt = AgentMemoryRules.factsPrompt("Ada", facts, "[...] 对话");
        assertThat(prompt).contains("f1｜用户偏好｜人写｜回答用中文", "f2｜项目理解｜整理｜看板项目给 A 客户",
                "不要 UPDATE 也不要 DELETE", "ADD|类别|内容", "NONE");
    }

    @Test
    void theTranscriptIsStampedOldestFirst() {
        String transcript = AgentMemoryRules.transcript(messages(2, 0), ZoneId.of("Asia/Shanghai"));
        assertThat(transcript).startsWith("[2026-11-05 09:59] 用户：msg 0").contains("助手：msg 1");
    }

    @Test
    void aNewSessionReadsWholeMessagesUpToItsBudgetAndOnlyTheOldestThatDoesNotFitIsShortened() {
        Instant t = Instant.parse("2026-11-09T06:58:00Z");
        String outline = "大纲开头" + "课".repeat(9_600) + "第16节结尾";
        List<ChatMessage> chat = List.of(
                new ChatMessage("old", "s", MessageRole.USER, "很早的话", t.minusSeconds(600)),
                new ChatMessage("outline", "s", MessageRole.USER, outline, t),
                new ChatMessage("ok1", "s", MessageRole.USER, "确认", t.plusSeconds(30)),
                new ChatMessage("done", "s", MessageRole.ASSISTANT, "任务完成了", t.plusSeconds(60)));
        ZoneId zone = ZoneId.of("Asia/Shanghai");

        // Room for everything: the ~9,600-character outline comes over whole, not cut at 2,000.
        String all = AgentMemoryRules.carryOver(chat, zone, 60_000);
        assertThat(all).contains(outline, "很早的话").endsWith("助手：任务完成了");
        assertThat(all.indexOf("很早的话")).isLessThan(all.indexOf("大纲开头"));

        // Too little room: the newest come first; the outline keeps its start and end and says how to read it all,
        // and nothing older than it is carried.
        String tight = AgentMemoryRules.carryOver(chat, zone, 5_000);
        assertThat(tight).contains("大纲开头", "第16节结尾", "中间省略", "chat_history_read 读取消息 outline", "用户：确认")
                .doesNotContain("很早的话");
    }
}
