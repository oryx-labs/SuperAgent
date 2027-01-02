package com.superagent.agent.chat;

import com.superagent.agent.log.AgentLogService;
import com.superagent.agent.memory.AgentMemoryService;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.AgentRunner;
import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.SessionStatus;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.settings.SettingsService;
import com.superagent.skills.SkillService;
import com.superagent.worker.hub.PersonalRuns;
import com.superagent.worker.hub.RunLocations;
import com.superagent.worker.hub.WorkspacePlacement;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** While someone types to an agent on their own computer, its CLI is started for the turn their message will be. */
class PrewarmTest {

    private static final String WS = "worker:w1:/home/alice/.superagent-worker/ws/a1";

    private final ChatStore store = mock(ChatStore.class);
    private final AgentRunner qoder = mock(AgentRunner.class);
    private final RunLocations locations = mock(RunLocations.class);
    private final PersonalRuns personal = mock(PersonalRuns.class);
    private final WorkspacePlacement placement = mock(WorkspacePlacement.class);
    private final Agent agent = new Agent("a1", "Ada", null, null, null, null, AgentStatus.ACTIVE, "alice",
            AgentKind.STANDARD, Instant.now(), Instant.now());
    private final ChatService chat;

    PrewarmTest() {
        AgentLogService runLog = mock(AgentLogService.class);
        AgentMemoryService memory = new AgentMemoryService(null, store, null, null, null, null, null, null, null, List.of(),
                10, 2, 30, 3, "Asia/Shanghai", 10, 60000, runLog) {
            @Override public boolean modelChanged(String agentId, String model) { return false; }
            @Override public String read(Agent a) { return "记忆"; }
        };
        AgentStore agents = mock(AgentStore.class);
        com.superagent.core.agent.AgentMemberStore members = mock(com.superagent.core.agent.AgentMemberStore.class);
        when(members.members("a1")).thenReturn(List.of());
        when(agents.find("a1")).thenReturn(Optional.of(agent));
        SkillService skills = mock(SkillService.class);
        when(skills.forAgent(anyString(), anyString())).thenReturn(List.of());
        when(skills.index(any(), anyBoolean())).thenReturn("");
        when(qoder.type()).thenReturn(AgentType.QODER);
        when(qoder.prewarmChat(any(), any())).thenReturn(true);
        Instant t = Instant.now().minusSeconds(60);
        when(store.listSessionsByAgent("a1")).thenReturn(List.of(new ChatSession("s1", "Ada", AgentType.QODER, "q1", WS,
                "a1", SessionStatus.ACTIVE, t, t, "local:qoder", ChatSession.FIRST, 0)));
        chat = new ChatService(store, agents, mock(SettingsService.class), null, null, null, skills, memory, runLog,
                List.of(qoder), mock(com.superagent.runtime.mcp.McpGrants.class), members, null, "/tmp/sa-prewarm", "",
                "Read", false, 1000, false, "");
        when(placement.fits(anyString(), anyString(), any())).thenReturn(true);
        when(placement.usable(anyString())).thenReturn(true);
        chat.setPlacement(placement);
        chat.setRunLocations(locations);
        chat.setPersonalRuns(personal);
        when(personal.onTheirAccount(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void onTheirOwnComputerTheCliStartsWithTheTurnsShapeAndNoPrompt() {
        when(locations.forAgent("alice", "a1")).thenReturn(RunLocations.MY_COMPUTER);
        when(personal.ownerOf(WS)).thenReturn(Optional.of("alice"));

        assertThat(TenantContext.call("A", () -> chat.prewarm("a1", "alice", "local:qoder", null))).isTrue();

        ArgumentCaptor<AgentRunRequest> sent = ArgumentCaptor.forClass(AgentRunRequest.class);
        verify(qoder, timeout(5000)).prewarmChat(sent.capture(), any());
        AgentRunRequest r = sent.getValue();
        assertThat(r.sessionId()).isEqualTo("s1");
        assertThat(r.workspaceDir()).isEqualTo(WS);
        assertThat(r.prompt()).isEmpty();
        assertThat(r.systemPrompt()).as("the instructions it starts with, as the first turn sends them").isNotNull();
        assertThat(r.credential()).as("their own sign-in").isNull();
    }

    /**
     * A chat on an employee's own computer writes only its own workspace, as one in the cloud does: the directories
     * they allow there are a bound for tasks on their repositories, not places a conversation edits (changing a
     * project's code goes through a coding task, on a copy, verified and reviewed before it is merged).
     */
    @Test
    void onTheirOwnComputerAChatWritesOnlyItsOwnWorkspace() {
        when(locations.forAgent("alice", "a1")).thenReturn(RunLocations.MY_COMPUTER);
        when(personal.ownerOf(WS)).thenReturn(Optional.of("alice"));

        assertThat(TenantContext.call("A", () -> chat.prewarm("a1", "alice", "local:qoder", null))).isTrue();

        ArgumentCaptor<AgentRunRequest> sent = ArgumentCaptor.forClass(AgentRunRequest.class);
        verify(qoder, timeout(5000)).prewarmChat(sent.capture(), any());
        AgentRunRequest r = sent.getValue();
        assertThat(r.addDirs()).as("no directory beyond its workspace").isNullOrEmpty();
        assertThat(r.allowedTools()).doesNotContain("Edit", "Write");
        assertThat(r.systemPrompt()).contains("编码任务");
    }

    @Test
    void nothingStartsAheadInTheCloudOrForSomeoneWhoCantOpenTheAgent() {
        when(locations.forAgent("alice", "a1")).thenReturn(RunLocations.CLOUD);
        when(personal.ownerOf(WS)).thenReturn(Optional.empty());
        assertThat(TenantContext.call("A", () -> chat.prewarm("a1", "alice", "local:qoder", null))).isFalse();

        when(personal.ownerOf(WS)).thenReturn(Optional.of("alice"));
        assertThat(TenantContext.call("A", () -> chat.prewarm("a1", "mallory", "local:qoder", null))).isFalse();
        verify(qoder, never()).prewarmChat(any(), any());
    }
}
