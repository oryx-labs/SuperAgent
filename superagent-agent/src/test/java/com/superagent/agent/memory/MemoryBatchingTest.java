package com.superagent.agent.memory;

import com.superagent.agent.log.AgentLogService;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentSessionState;
import com.superagent.core.agent.AgentSessionStateStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.memory.MemoryDigest;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Long conversations are condensed batch by batch, and a full memory keeps new facts in a digest. */
class MemoryBatchingTest {

    private static final class InMemorySessions implements AgentSessionStateStore {
        final Map<String, AgentSessionState> rows = new HashMap<>();
        final Map<String, Instant> deletedAt = new HashMap<>();
        @Override public Optional<AgentSessionState> find(String id) {
            return deletedAt.containsKey(id) ? Optional.empty() : Optional.ofNullable(rows.get(id));
        }
        @Override public AgentSessionState save(AgentSessionState s) {
            deletedAt.remove(s.agentId());
            rows.put(s.agentId(), s);
            return s;
        }
        @Override public void softDelete(String id, String by, String reason, Instant at) {
            if (rows.containsKey(id)) deletedAt.putIfAbsent(id, at);
        }
    }

    private final InMemorySessions sessions = new InMemorySessions();
    private final InMemoryMemory store = new InMemoryMemory();
    private final List<String> prompts = new ArrayList<>();
    private String mergeAnswer = "NONE";
    private String digestAnswer = "- 这一段在聊日常";

    private final AgentMemoryService memory = new AgentMemoryService(null, null, sessions, store, store, store, store, null,
            null, List.of(), 10, 2, 30, 3, "Asia/Shanghai", 10, 10, mock(AgentLogService.class)) {
        @Override
        String summarize(Agent agent, String prompt) {
            prompts.add(prompt);
            return prompt.contains("## 分段摘要") ? mergeAnswer : digestAnswer;
        }
    };
    private final Agent agent = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, Instant.now(), Instant.now());

    @Test
    void aLongConversationIsCondensedInBatchesAndTheCursorReachesTheLastMessage() {
        Instant start = Instant.parse("2026-11-05T01:00:00Z");
        List<ChatMessage> fresh = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            fresh.add(new ChatMessage("m" + i, "s1", i % 2 == 0 ? MessageRole.USER : MessageRole.ASSISTANT,
                    "msg " + i + " " + "长".repeat(1900), start.plusSeconds(i)));
        }
        mergeAnswer = "ADD|用户偏好|用户喜欢简短回答";

        memory.consolidate(agent, fresh);

        List<MemoryDigest> digests = store.list(MemoryScope.AGENT, "a1", 50);
        assertThat(digests).hasSizeGreaterThan(1);
        assertThat(digests).allSatisfy(d -> {
            assertThat(d.status()).isEqualTo(MemoryDigest.Status.PRODUCED);
            assertThat(d.digestText()).isNotBlank();
        });
        assertThat(digests.stream().mapToInt(MemoryDigest::messageCount).sum()).isEqualTo(45);
        assertThat(digests).extracting(MemoryDigest::fromMessageId).doesNotHaveDuplicates();
        assertThat(digests.get(0).toMessageId()).isEqualTo("m44");
        assertThat(digests.get(digests.size() - 1).fromMessageId()).isEqualTo("m0");
        assertThat(store.pendingMerge(MemoryScope.AGENT, "a1")).isEmpty();
        assertThat(memory.facts(agent)).extracting(MemoryFact::text).containsExactly("用户喜欢简短回答");
        // Every batch got its own digest prompt, then one merge prompt saw all the segments.
        assertThat(prompts).hasSize(digests.size() + 1);
        assertThat(prompts.get(prompts.size() - 1)).contains("## 分段摘要").contains("这一段在聊日常");
        assertThat(sessions.find("a1")).get().extracting(AgentSessionState::summarizedUntil)
                .isEqualTo(fresh.get(fresh.size() - 1).createdAt());
    }

    @Test
    void blockedEntriesAreNotAppendedTwiceToThePendingDigest() {
        Instant at = Instant.parse("2026-11-05T01:00:00Z");
        for (int i = 0; i < AgentMemoryService.MAX_FACTS; i++) {
            store.save(new MemoryFact("f" + i, MemoryScope.AGENT, "a1", "项目理解", "已有事实 " + i,
                    MemoryFact.Status.ACTIVE, null, 0.7, false, "model", null, at, at, null, 0));
        }
        mergeAnswer = "ADD|用户偏好|新偏好";
        digestAnswer = "- 这一段在聊偏好";

        memory.consolidate(agent, List.of(new ChatMessage("m1", "s1", MessageRole.USER, "记住我喜欢简短", at)));
        memory.consolidate(agent, List.of());

        assertThat(store.pendingMerge(MemoryScope.AGENT, "a1")).singleElement().satisfies(d -> {
            assertThat(d.digestText().split("新偏好", -1)).hasSize(2);
            assertThat(d.digestText()).containsOnlyOnce("## 待合并的新条目");
        });
    }

    @Test
    void aFullMemoryKeepsNewFactsInAPendingDigestInsteadOfDroppingThem() {
        Instant at = Instant.parse("2026-11-05T01:00:00Z");
        for (int i = 0; i < AgentMemoryService.MAX_FACTS; i++) {
            store.save(new MemoryFact("f" + i, MemoryScope.AGENT, "a1", "项目理解", "已有事实 " + i,
                    MemoryFact.Status.ACTIVE, null, 0.7, false, "model", null, at, at, null, 0));
        }
        mergeAnswer = "ADD|用户偏好|新偏好";
        digestAnswer = "- 新偏好";

        memory.consolidate(agent, List.of(new ChatMessage("m1", "s1", MessageRole.USER, "记住我喜欢简短", at)));

        assertThat(memory.facts(agent)).hasSize(AgentMemoryService.MAX_FACTS)
                .noneMatch(f -> f.text().equals("新偏好"));
        assertThat(store.pendingMerge(MemoryScope.AGENT, "a1")).singleElement()
                .satisfies(d -> {
                    assertThat(d.status()).isEqualTo(MemoryDigest.Status.PENDING_MERGE);
                    assertThat(d.digestText()).contains("新偏好");
                });
        assertThat(sessions.find("a1")).get().extracting(AgentSessionState::summarizedUntil).isNotNull();

        // Once room is freed, the pending digest is merged without any new messages.
        MemoryFact first = store.facts.get("f0");
        store.save(new MemoryFact(first.id(), first.scope(), first.scopeId(), first.category(), first.text(),
                MemoryFact.Status.DELETED, first.sourceRef(), first.confidence(), first.pinned(), first.createdBy(),
                "alice", first.createdAt(), at, first.lastUsedAt(), first.useCount()));
        memory.consolidate(agent, List.of());

        assertThat(store.pendingMerge(MemoryScope.AGENT, "a1")).isEmpty();
        assertThat(memory.facts(agent)).hasSize(AgentMemoryService.MAX_FACTS)
                .anyMatch(f -> f.text().equals("新偏好"));
        assertThat(store.list(MemoryScope.AGENT, "a1", 10)).allSatisfy(
                d -> assertThat(d.status()).isEqualTo(MemoryDigest.Status.PRODUCED));
    }
}
