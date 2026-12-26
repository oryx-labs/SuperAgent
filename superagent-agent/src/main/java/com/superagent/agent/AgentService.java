package com.superagent.agent;

import com.superagent.agent.chat.ChatService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.agent.memory.AgentMemoryService;
import com.superagent.api.agent.AgentDto;
import com.superagent.api.agent.AgentMemoryDto;
import com.superagent.api.agent.AgentMemberDto;
import com.superagent.api.agent.CreateAgentRequest;
import com.superagent.api.agent.UpdateAgentRequest;
import com.superagent.api.chat.ChatSegmentDto;
import com.superagent.api.chat.CreateSessionRequest;
import com.superagent.api.chat.SessionDto;
import com.superagent.api.memory.MemoryExportDto;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentCharacters;
import com.superagent.core.agent.AgentKind;
import com.superagent.core.agent.AgentMember;
import com.superagent.core.agent.AgentMemberStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.memory.MemoryPortability;
import com.superagent.core.notice.NoticeEvents;
import com.superagent.core.tenant.CompanyStarted;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.platform.user.PeopleDirectory;
import com.superagent.skills.SkillService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Manages Agents (personas). Every agent belongs to one user and is visible only to them; an
 * agent that isn't the caller's reads as "not found", so ids can't be probed. Each user also
 * has exactly one built-in {@link AgentKind#SUPER SuperAgent}, created on first use, which can't
 * be deleted and whose leader character is fixed by the platform.
 *
 * <p>Phase 1 is strictly one agent to one chat session: creating an agent immediately provisions
 * its owning session (via {@link ChatService}) so "open the agent → chat" works right away.
 * Deletion is a soft delete; the owning session (and its history) is kept.
 */
@Service
public class AgentService implements com.superagent.core.project.ProjectLeads {

    private static final Logger log = LoggerFactory.getLogger(AgentService.class);

    /** Built-in emoji person avatars; a new agent gets a random one unless the user picks. */
    public static final List<String> AVATARS = List.of(
            "🧑‍💻", "👩‍💻", "👨‍💻", "🧑‍🔬", "👩‍🔬", "👨‍🔬", "🧑‍🎨", "👩‍🎨",
            "🧑‍🚀", "👩‍🚀", "🧑‍🏫", "👩‍🏫", "🧑‍💼", "👩‍💼", "👨‍💼", "🧑‍🔧",
            "👩‍🔧", "🧑‍⚕️", "🧑‍🍳", "🧑‍🎓", "🕵️", "🧙", "🦸", "🥷");

    public static final String SUPER_AGENT_NAME = "SuperAgent";
    /** How many agents one person may have when agents make them in chat (a model looping can't fill the list). */
    static final int MAX_AGENTS_PER_USER = 50;
    private static final String SUPER_AGENT_AVATAR = "🦸";

    private final AgentStore store;
    private final ChatService chatService;
    private final SkillService skills;
    private final AgentMemoryService memory;
    private final AgentMemberStore members;
    private final ApplicationEventPublisher events;
    private final UserStore users;
    private final PeopleDirectory people;
    private final Object superLock = new Object();
    private AgentLogService runLog; // null in tests: no audit trail

    public AgentService(AgentStore store, ChatService chatService, SkillService skills, AgentMemoryService memory,
                        AgentMemberStore members, UserStore users,
                        ApplicationEventPublisher events, PeopleDirectory people) {
        this.events = events;
        this.members = members;
        this.users = users;
        this.people = people;
        this.store = store;
        this.chatService = chatService;
        this.skills = skills;
        this.memory = memory;
        this.access = new AgentPermissions(store, members);
    }

    // Who may use and manage which agent: the owner / collaborator / project facts, then the company's permissions.
    private AgentPermissions access;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAccess(AgentPermissions access) {
        this.access = access;
    }

    public AgentDto create(CreateAgentRequest request, String owner) {
        String name = request == null || request.name() == null || request.name().isBlank()
                ? "New agent" : request.name().trim();
        Agent agent = newAgent(owner, name, request == null ? null : request.avatar(),
                request == null ? null : request.character(), request == null ? null : request.persona(),
                request == null ? null : request.model(), AgentKind.STANDARD);
        if (request != null && request.skillIds() != null) {
            skills.setAgentSkills(agent.id(), request.skillIds(), owner);
        }
        return toDto(agent, chatService.currentSessionId(agent.id()), owner);
    }

    /** A project's lead agent: the project owner's, shared with its members through the project. */
    @Override
    public String createLead(String owner, String projectName) {
        String persona = "你是项目「" + projectName + "」的主 Agent，项目的每个成员都会来找你。你负责协调这个项目的工作："
                + "理解成员要做的事，结合项目说明、资料和项目记忆给出判断；适合别的 Agent 做的事，用 agent_list 看正在和你说话的成员"
                + "自己有哪些 Agent，再用 agent_handoff 交给最合适的那个（先出确认表，成员确认后才交）；项目里形成的结论和约定写进项目记忆。";
        return newAgent(owner, projectName, null, null, persona, null, AgentKind.STANDARD).id();
    }

    /** An agent the user's SuperAgent makes for them: an ordinary agent, like one they made themselves. */
    public Agent createTeamMember(String owner, String name, String avatar, String persona,
                                  String model, List<String> skillIds) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A team member needs a name");
        }
        Agent agent = newAgent(owner, name.trim(), avatar, null, persona, model, AgentKind.STANDARD);
        if (skillIds != null) {
            skills.setAgentSkills(agent.id(), skillIds, owner);
        }
        return agent;
    }

    /**
     * An agent another agent made for {@code owner} in a chat. It is theirs like one they made themselves, and sits in
     * the owner's sidebar group of the agent that made it (if that one is in a group). No two of the owner's agents
     * share a name, so the user can tell them apart.
     */
    public Agent createChild(String owner, String fromAgentId, String name, String persona, String character, String model,
                             List<String> skillIds) {
        String clean = trimToNull(name);
        if (clean == null) {
            throw new IllegalArgumentException("新 Agent 需要一个名称");
        }
        List<Agent> mine = owned(owner);
        if (mine.size() >= MAX_AGENTS_PER_USER) {
            throw new IllegalArgumentException("你已经有 " + mine.size() + " 个 Agent，到上限了；请复用已有的，或先删掉不用的");
        }
        if (mine.stream().anyMatch(a -> a.name().equalsIgnoreCase(clean))) {
            throw new IllegalArgumentException("已经有一个叫「" + clean + "」的 Agent 了，换个名字，或者直接用它");
        }
        Agent agent = newAgent(owner, clean, null, character, persona, model, AgentKind.STANDARD);
        if (skillIds != null && !skillIds.isEmpty()) {
            skills.setAgentSkills(agent.id(), skillIds, owner);
        }
        if (groups != null && fromAgentId != null) {
            String group = groups.placements(owner).get(fromAgentId);
            if (group != null) {
                groups.place(owner, agent.id(), group);
            }
        }
        return agent;
    }

    private Agent newAgent(String owner, String name, String avatar, String character, String persona, String model,
                           AgentKind kind) {
        String requested = trimToNull(avatar);
        Instant now = Instant.now();
        Agent agent = new Agent(UUID.randomUUID().toString(), name,
                requested != null ? validAvatar(requested) : AVATARS.get(ThreadLocalRandom.current().nextInt(AVATARS.size())),
                validCharacter(trimToNull(character)), trimToNull(persona), trimToNull(model), AgentStatus.ACTIVE,
                owner, kind, now, now);
        store.create(agent);
        // Provision the owning session so the agent is chat-ready on first open. No session (no Worker online to place
        // its workspace, say): take the agent back, so nothing is left without a conversation to open.
        try {
            SessionDto session = chatService.createSession(new CreateSessionRequest(null, name, agent.model(), agent.id()));
            log.info("created {} agent {} ({}) for {} with session {}", kind, agent.id(), name, owner, session.id());
        } catch (RuntimeException e) {
            store.update(agent.deleted());
            throw e;
        }
        return agent;
    }

    /** The user's agents (their SuperAgent first, created now if they have none yet), then agents shared with them. */
    public List<AgentDto> list(String owner) {
        ensureSuperAgent(owner);
        Map<String, Integer> saved = order == null ? Map.of() : order.positions(owner);
        List<Agent> mine = owned(owner).stream().filter(a -> access.permits(owner, a, AgentPermissions.USE)).toList();
        List<AgentDto> out = new ArrayList<>();
        mine.stream().filter(Agent::isSuper).forEach(a -> out.add(toDto(a, ensureSession(a), owner)));
        sidebarOrder(mine.stream().filter(a -> !a.isSuper()).toList(), saved)
                .forEach(a -> out.add(toDto(a, ensureSession(a), owner)));
        sidebarOrder(sharedWith(owner), saved).forEach(a -> out.add(toDto(a, chatService.currentSessionId(a.id()), owner)));
        return out;
    }

    /** Never-dragged agents first, newest created on top; dragged ones after, by saved position. Editing an agent moves nothing. */
    private static List<Agent> sidebarOrder(List<Agent> agents, Map<String, Integer> saved) {
        return agents.stream().sorted(Comparator
                .comparing((Agent a) -> saved.containsKey(a.id()))
                .thenComparing(a -> saved.getOrDefault(a.id(), 0))
                .thenComparing(Agent::createdAt, Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }

    /** Saves the order of one sidebar group for this user; only agents they can see count, the SuperAgent never does. */
    public void reorder(String user, List<String> agentIds) {
        if (order == null || agentIds == null) {
            return;
        }
        List<String> visible = new ArrayList<>(owned(user).stream().map(Agent::id).toList());
        sharedWith(user).forEach(a -> visible.add(a.id()));
        java.util.Set<String> superIds = new java.util.HashSet<>();
        owned(user).stream().filter(Agent::isSuper).forEach(a -> superIds.add(a.id()));
        for (String id : agentIds) {
            if (!visible.contains(id) || superIds.contains(id)) {
                throw new AgentNotFoundException(id);
            }
        }
        order.save(user, agentIds.stream().distinct().toList());
    }

    /** The user's live agents, in the store's order (most recently updated first). */
    public List<Agent> owned(String owner) {
        return store.list().stream()
                .filter(a -> a.status() != AgentStatus.DELETED && Objects.equals(a.owner(), owner))
                .toList();
    }

    /**
     * Agents the user may work with: their own plus those shared with them (directly or through a project), leaving
     * out the SuperAgent itself, deleted or suspended agents, and any the user can't use. Read-only: no session or
     * SuperAgent is created.
     */
    public List<Agent> visibleTo(String user) {
        if (user == null || user.isBlank()) {
            return List.of();
        }
        java.util.Map<String, Agent> byId = new java.util.LinkedHashMap<>();
        owned(user).forEach(a -> byId.put(a.id(), a));
        sharedWith(user).forEach(a -> byId.putIfAbsent(a.id(), a));
        return byId.values().stream()
                .filter(a -> !a.isSuper())
                .filter(a -> a.status() == AgentStatus.ACTIVE)
                .filter(a -> access.permits(user, a, AgentPermissions.USE))
                .toList();
    }

    /** The user's SuperAgent, created (with its session) the first time it's needed. */
    public Agent ensureSuperAgent(String owner) {
        synchronized (superLock) {
            Agent found = findSuperAgent(owner).orElse(null);
            if (found == null) {
                return newAgent(owner, SUPER_AGENT_NAME, SUPER_AGENT_AVATAR, null, null, null, AgentKind.SUPER);
            }
            ensureSession(found);
            return found;
        }
    }

    /**
     * The agent's current session, created when it has none: an agent made while no Worker was online could have been
     * left without one (older data), and an agent without a session cannot be opened in the chat. When it can't be
     * made now (still no Worker to place a workspace on), the agent is listed without one and the next list retries.
     */
    private String ensureSession(Agent agent) {
        String sessionId = chatService.currentSessionId(agent.id());
        if (sessionId != null) {
            return sessionId;
        }
        try {
            SessionDto made = chatService.createSession(new CreateSessionRequest(null, agent.name(), agent.model(), agent.id()));
            log.info("agent {} ({}) had no session: created {}", agent.id(), agent.name(), made.id());
            return made.id();
        } catch (RuntimeException e) {
            log.warn("agent {} ({}) has no session and one could not be made now: {}", agent.id(), agent.name(), e.getMessage());
            return null;
        }
    }

    public Optional<Agent> findSuperAgent(String owner) {
        return owned(owner).stream().filter(Agent::isSuper).findFirst();
    }

    public AgentDto get(String id, String user) {
        Agent agent = requireViewer(id, user);
        return toDto(agent, chatService.currentSessionId(id), user);
    }

    /** The agent if it is the user's and live; throws {@link AgentNotFoundException} otherwise. */
    /** The agent's name, for labels (null when it's gone). */
    public String findName(String id) {
        return store.find(id).map(Agent::name).orElse(null);
    }

    public Agent require(String id, String owner) {
        Agent agent = store.find(id)
                .filter(a -> a.status() != AgentStatus.DELETED && Objects.equals(a.owner(), owner))
                .orElseThrow(() -> new AgentNotFoundException(id));
        if (agent.status() == AgentStatus.SUSPENDED) {
            throw new AgentForbiddenException("此 Agent 已被管理员停用");
        }
        if (!access.permits(owner, agent, AgentPermissions.MANAGE)) {
            throw new AgentForbiddenException("公司的权限设置不允许你管理这个 Agent");
        }
        return agent;
    }

    public AgentDto update(String id, UpdateAgentRequest request, String owner) {
        Agent agent = require(id, owner);
        String avatar = trimToNull(request.avatar()) == null ? agent.avatar() : validAvatar(request.avatar().trim());
        String model = keepOrClear(request.model(), agent.model());
        String tier = keepOrClear(request.tier(), agent.tier());
        Agent updated;
        if (agent.isSuper()) {
            // The leader's name and character are the platform's; only its look, model and skills are the user's.
            updated = new Agent(agent.id(), agent.name(), avatar, null, null, model, agent.status(), agent.owner(),
                    agent.kind(), agent.createdAt(), Instant.now(), tier);
        } else {
            String name = request.name() == null || request.name().isBlank() ? agent.name() : request.name().trim();
            // character is always sent by the edit form: null/blank switches the agent to a custom character.
            updated = new Agent(agent.id(), name, avatar, validCharacter(keepOrClear(request.character(), agent.character())),
                    keepOrClear(request.persona(), agent.persona()), model, agent.status(), agent.owner(),
                    agent.kind(), agent.createdAt(), Instant.now(), tier);
        }
        store.update(updated);
        if (request.skillIds() != null) {
            skills.setAgentSkills(id, request.skillIds(), agent.owner());
        }
        return toDto(updated, chatService.currentSessionId(id), owner);
    }

    /**
     * Merge-update from a chat tool: only the fields the caller passed are touched, the rest keep their value
     * (as in {@link #update}). {@code skillIds} null keeps
     * the bound skills; a list (empty or not) replaces them. A SuperAgent's name and character are platform-fixed and
     * never change; if that's all the request wanted, nothing is written and a notice is returned.
     *
     * @return a short summary the tool hands back to the agent, naming what changed.
     */
    public String mergeUpdate(String owner, String id, String name, String persona, String character, String model,
                              List<String> skillIds) {
        Agent agent = require(id, owner);
        boolean wantsName = name != null;
        boolean wantsPersona = persona != null;
        boolean wantsCharacter = character != null;
        boolean wantsModel = model != null;
        boolean wantsSkills = skillIds != null;
        if (!wantsName && !wantsPersona && !wantsCharacter && !wantsModel && !wantsSkills) {
            throw new IllegalArgumentException("没有要修改的字段");
        }
        boolean blockedName = agent.isSuper() && wantsName;
        boolean blockedChar = agent.isSuper() && wantsCharacter;
        boolean effective = wantsPersona || wantsModel || wantsSkills
                || (wantsName && !agent.isSuper()) || (wantsCharacter && !agent.isSuper());
        if (!effective) {
            return "SuperAgent 的名称和性格是平台固定的，不能修改。";
        }
        AgentDto dto = update(id, new UpdateAgentRequest(name, persona, model, null, character, skillIds, null), owner);
        List<String> changed = new ArrayList<>();
        if (wantsName && !agent.isSuper() && !Objects.equals(agent.name(), dto.name())) changed.add("名称");
        if (wantsCharacter && !agent.isSuper() && !Objects.equals(agent.character(), dto.character())) changed.add("性格");
        if (wantsPersona && !Objects.equals(agent.persona(), dto.persona())) changed.add("人设");
        if (wantsModel && !Objects.equals(agent.model(), dto.model())) changed.add("模型");
        if (wantsSkills) changed.add("技能");
        if (runLog != null) {
            runLog.info(agent, AgentLogService.SETTINGS,
                    owner + " 修改了 " + (changed.isEmpty() ? "设定" : String.join("、", changed)), null);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(changed.isEmpty() ? "设定没有变化。" : "已修改" + String.join("、", changed) + "。");
        if (blockedName || blockedChar) {
            sb.append("SuperAgent 的名称和性格不能修改。");
        }
        sb.append("用一两句话告诉用户改了什么。");
        return sb.toString();
    }

    public void delete(String id, String owner) {
        Agent agent = require(id, owner);
        if (agent.isSuper()) {
            throw new IllegalArgumentException("SuperAgent can't be deleted");
        }
        if (projects != null && projects.isLead(id)) {
            throw new IllegalArgumentException("这是项目的主 Agent，跟着项目走，不能单独删除");
        }
        store.update(agent.deleted());
        memory.forget(agent, owner); // the agent's memory is marked deleted with it; its chat history is kept too
    }

    /** Its sessions, newest first; callers check access first. */
    public List<com.superagent.api.chat.AgentSessionDto> sessions(String id) {
        return chatService.agentSessions(id);
    }

    /** The agent's whole conversation: every session it has had, oldest first. */
    public List<ChatSegmentDto> history(String id, String user) {
        return chatService.agentHistory(requireViewer(id, user).id());
    }

    /** Where each reply's time went, for everyone who can read the conversation. */
    public List<com.superagent.api.timing.TurnTimingDto> timings(String id, String user) {
        List<String> sessions = chatService.agentHistorySessions(requireViewer(id, user).id());
        return chatService.timings(sessions).stream().map(com.superagent.api.timing.TurnTimingDto::of).toList();
    }

    /** Where the CLI compacted the conversation's context: {messageId, trigger, pre, post}, oldest first. */
    public List<java.util.Map<String, Object>> compactions(String id, String user) {
        List<String> sessions = chatService.agentHistorySessions(requireViewer(id, user).id());
        return chatService.compactions(sessions).stream().map(e -> {
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("messageId", e.messageId());
            m.put("at", e.createdAt());
            m.put("detail", e.payload());
            return m;
        }).toList();
    }

    /** Only built-ins are accepted, so an avatar is always a known, short emoji. */
    private static String validAvatar(String avatar) {
        if (!AVATARS.contains(avatar)) {
            throw new IllegalArgumentException("Unknown avatar; choose one of the built-in avatars");
        }
        return avatar;
    }

    private static String validCharacter(String key) {
        if (key != null && AgentCharacters.find(key).isEmpty()) {
            throw new IllegalArgumentException("Unknown character: " + key);
        }
        return key;
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** An update's field: null (left out) keeps the current value, blank clears it. */
    private static String keepOrClear(String sent, String current) {
        return sent == null ? current : trimToNull(sent);
    }

    private AgentDto toDto(Agent a, String sessionId, String viewer) {
        List<AgentMemberDto> people = new ArrayList<>();
        people.add(new AgentMemberDto(a.owner(), displayName(a.owner()), "owner"));
        members.members(a.id()).forEach(m -> people.add(new AgentMemberDto(m.username(), displayName(m.username()),
                "collaborator")));
        String group = groups == null || viewer == null ? null : groups.placements(viewer).get(a.id());
        return new AgentDto(a.id(), a.name(), a.avatar(), a.character(), a.persona(), a.model(), skills.agentSkillIds(a.id()),
                a.status().name().toLowerCase(), a.kind().name().toLowerCase(), sessionId,
                a.createdAt(), a.updatedAt(), a.owner(), Objects.equals(a.owner(), viewer) ? "owner" : "collaborator",
                people, shareable(a), a.tier(), group);
    }

    // --- memory ---

    /** Members may read the agent's memory; only its owner changes it. */
    public AgentMemoryDto memory(String id, String user) {
        return memoryView(requireViewer(id, user), user);
    }

    private AgentMemoryDto memoryView(Agent agent, String user) {
        List<AgentMemoryDto.Fact> facts = memory.facts(agent, user).stream()
                .map(f -> new AgentMemoryDto.Fact(f.id(), f.category(), f.text(), f.sourceRef(), f.confidence(),
                        f.pinned(), f.createdBy(), f.createdAt(), f.updatedAt(), f.useCount(), f.lastUsedAt()))
                .toList();
        List<AgentMemoryDto.Digest> digests = memory.digests(agent).stream()
                .map(d -> new AgentMemoryDto.Digest(d.id(), d.fromAt(), d.toAt(), d.fromMessageId(), d.toMessageId(),
                        d.messageCount(), d.digestText(), d.status().name(), d.createdAt()))
                .toList();
        return new AgentMemoryDto(memory.read(agent), memory.updatedAt(agent), Objects.equals(agent.owner(), user),
                memory.distilling(agent.id()), facts, digests);
    }

    /** The agent writes a fact of its own memory in a run {@code user} set off (who must be able to see it). */
    public com.superagent.core.memory.MemoryFact writeOwnMemory(Agent agent, String user, String category,
                                                                String text, String sourceRef) {
        return memory.addByAgent(agent, user, category, text, sourceRef);
    }

    /** A fact only {@code user} may see (content read with their own credential; never in the shared summary). */
    public com.superagent.core.memory.MemoryFact writePrivateMemory(Agent agent, String user, String category,
                                                                    String text, String sourceRef) {
        return memory.addPrivateByAgent(agent, user, category, text, sourceRef);
    }

    /** The agent writes a fact about the running task, for whoever set the run off. */
    public com.superagent.core.memory.MemoryFact writeTaskMemory(Agent agent, String user, String taskId, String category,
                                                                 String text, String sourceRef) {
        return memory.addTaskFact(agent, taskId, user, category, text, sourceRef);
    }

    /**
     * The SuperAgent writes a fact into {@code user}'s personal memory on their behalf.
     * Only a SuperAgent may do this; a regular agent calling this would be a logic error.
     */
    public com.superagent.core.memory.MemoryFact writeUserMemory(Agent agent, String user, String category,
                                                                  String text, String sourceRef) {
        return memory.addUserFact(agent, user, category, text, sourceRef);
    }

    /** Only the owner may edit the agent's memory. */
    public AgentMemoryDto addFact(String id, String user, String category, String text) {
        Agent agent = require(id, user);
        memory.addByPerson(agent, user, category, text);
        return memoryView(agent, user);
    }

    public AgentMemoryDto updateFact(String id, String user, String factId, String category, String text) {
        Agent agent = require(id, user);
        memory.updateByPerson(agent, user, factId, category, text);
        return memoryView(agent, user);
    }

    public AgentMemoryDto deleteFact(String id, String user, String factId) {
        Agent agent = require(id, user);
        memory.deleteByPerson(agent, user, factId);
        return memoryView(agent, user);
    }

    /** The agent's own memory facts matching {@code query}, as {@code memory_search} returns them. */
    public List<com.superagent.core.knowledge.KnowledgeHit> searchMemory(Agent agent, String user, String query,
                                                                         int limit) {
        return memory.search(agent, user, query, limit);
    }

    /** The SuperAgent's read-only memory search across every agent the user can see, each hit labelled by its agent. */
    public List<com.superagent.core.knowledge.KnowledgeHit> searchMemoryAcrossAgents(
            Agent superAgent, String user, String query, int limit) {
        return memory.searchAcrossAgents(superAgent, user, query, limit);
    }

    /** Only the owner may export the agent's memory. */
    public MemoryExportDto exportMemory(String id, String user) {
        return MemoryExportDto.from(memory.exportMemory(require(id, user)));
    }

    /** Only the owner may import into the agent's memory. */
    public MemoryExportDto.ImportResult importMemory(String id, String user, String mode, MemoryExportDto file) {
        MemoryPortability.File raw = file == null ? null : file.toFile();
        return MemoryExportDto.from(memory.importMemory(require(id, user), user, mode, raw));
    }

    /** Folds the conversation not in memory yet into it now, in the background. */
    public AgentMemoryDto distillMemory(String id, String user) {
        Agent agent = require(id, user);
        memory.distillNow(agent);
        return memoryView(agent, user);
    }

    private com.superagent.core.project.ProjectAccess projects; // null in tests: no projects

    /** The model its conversation runs on (the default, or the strongest that can run); null when none can. */
    public String model(String id, String user) {
        try {
            return chatService.resolveModel(requireViewer(id, user), user);
        } catch (com.superagent.core.error.ForbiddenException e) {
            return null;
        }
    }
    private com.superagent.core.agent.AgentGroupStore groups; // null in tests: no sidebar groups

    private com.superagent.core.agent.AgentOrderStore order; // null in tests: creation order

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOrder(com.superagent.core.agent.AgentOrderStore order) {
        this.order = order;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setGroups(com.superagent.core.agent.AgentGroupStore groups) {
        this.groups = groups;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRunLog(AgentLogService runLog) {
        this.runLog = runLog;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjects(com.superagent.core.project.ProjectAccess projects) {
        this.projects = projects;
        access.useProjects(projects);
    }

    // --- collaboration ---

    /** Owner or active collaborator: may see the agent's conversation and direct it. */
    public Agent requireViewer(String id, String user) {
        Agent agent = store.find(id).filter(a -> a.status() != AgentStatus.DELETED)
                .orElseThrow(() -> new AgentNotFoundException(id));
        if (agent.status() == AgentStatus.SUSPENDED) {
            throw new AgentForbiddenException("此 Agent 已被管理员停用");
        }
        if (access.relation(user, id) == null) {
            throw new AgentNotFoundException(id); // someone else's private agent reads as "not found"
        }
        if (!access.permits(user, agent, AgentPermissions.USE)) {
            throw new AgentForbiddenException("公司的权限设置不允许你使用这个 Agent");
        }
        return agent;
    }

    public boolean isMember(String agentId, String user) {
        return user != null && members.members(agentId).stream().anyMatch(m -> m.username().equals(user));
    }

    /** Agents others shared with the user, one by one or through a project they are in; live ones only. */
    private List<Agent> sharedWith(String user) {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>(members.agentsOf(user));
        if (projects != null) {
            ids.addAll(projects.agentsThroughProjects(user));
        }
        return ids.stream().map(store::find).flatMap(Optional::stream)
                .filter(a -> a.status() != AgentStatus.DELETED && !Objects.equals(a.owner(), user))
                .filter(a -> access.permits(user, a, AgentPermissions.USE))
                .toList();
    }

    /**
     * Every agent but the SuperAgent can be shared — the ones it hired included. The SuperAgent is the owner's own
     * leader: it acts on their requests and the messages their data sources receive.
     */
    private boolean shareable(Agent a) {
        return !a.isSuper();
    }

    /** Adds collaborators (owner only). They see the whole history, including what was said before they joined. */
    public AgentDto invite(String id, String owner, List<String> usernames) {
        Agent agent = require(id, owner);
        if (!shareable(agent)) {
            throw new IllegalArgumentException("This agent works on your private data and can't be shared");
        }
        Instant now = Instant.now();
        for (String raw : usernames == null ? List.<String>of() : usernames) {
            String name = raw == null ? "" : raw.strip();
            if (name.isEmpty()) {
                continue;
            }
            User user = people.resolve(name).filter(User::enabled)
                    .orElseThrow(() -> new IllegalArgumentException("No such user: " + name));
            if (user.id().equals(owner) || isMember(id, user.id())) {
                continue;
            }
            members.save(new AgentMember(id, user.id(), owner, true, now, now));
            events.publishEvent(new NoticeEvents.AgentShared(id, agent.name(), user.id(), displayName(owner)));
            log.info("agent {} shared by {} with {}", id, owner, user.id());
        }
        return toDto(agent, chatService.currentSessionId(id), owner);
    }

    /** User ids of the agent's active collaborators (the owner isn't one). */
    public List<String> memberUsernames(String id) {
        return members.members(id).stream().map(AgentMember::username).toList();
    }

    /** Whether the owner may share this agent at all (only the SuperAgent can't be). */
    public boolean canShare(String id, String owner) {
        return shareable(require(id, owner));
    }

    /** The owner removes someone, or a collaborator leaves (themselves). {@code who}: a user id or username. */
    public void removeMember(String id, String caller, String who) {
        String username = people.resolve(who).map(User::id).orElse(who);
        Agent agent = store.find(id).filter(a -> a.status() != AgentStatus.DELETED && access.relation(caller, id) != null)
                .orElseThrow(() -> new AgentNotFoundException(id));
        boolean self = Objects.equals(caller, username); // leaving is always allowed, even when using it no longer is
        if (!self && !Objects.equals(agent.owner(), caller)) {
            throw new AgentForbiddenException("Only the owner can remove collaborators");
        }
        if (!self && !access.permits(caller, agent, AgentPermissions.MANAGE)) {
            throw new AgentForbiddenException("公司的权限设置不允许你管理这个 Agent");
        }
        members.members(id).stream().filter(m -> m.username().equals(username)).findFirst()
                .ifPresent(m -> members.save(new AgentMember(id, username, m.addedBy(), false, m.createdAt(), Instant.now())));
        chatService.stopWatching(id, username); // a turn they're watching stops reaching them now, not when it ends
    }

    /** A person's name to show, from their user id. */
    public String displayName(String userId) {
        if (userId == null) {
            return null;
        }
        return people.find(userId).map(u -> u.displayName() == null || u.displayName().isBlank()
                ? u.username() : u.displayName()).orElse(userId);
    }

    /**
     * Employee handover: move every live agent owned by {@code fromUserId} to {@code toUserId}.
     * SuperAgents are demoted to STANDARD archive agents so the successor keeps their own SuperAgent.
     * Returns how many agents moved (including demoted SuperAgents).
     */
    public int transferOwnership(String fromUserId, String toUserId) {
        if (fromUserId == null || toUserId == null || fromUserId.equals(toUserId)) {
            return 0;
        }
        String label = displayName(fromUserId);
        String archiveName = (label == null || label.isBlank() ? fromUserId : label) + " · 工作档案";
        Instant now = Instant.now();
        int moved = 0;
        for (Agent agent : owned(fromUserId)) {
            Agent next = agent.isSuper()
                    ? agent.demoteSuperToArchive(toUserId, archiveName)
                    : agent.withOwner(toUserId);
            store.update(next);
            if (memory != null) {
                memory.transferOwner(next, toUserId);
            }
            // Successor becoming owner: drop their collaborator row if present.
            members.members(agent.id()).stream()
                    .filter(m -> m.username().equals(toUserId) && m.active())
                    .findFirst()
                    .ifPresent(m -> members.save(new AgentMember(agent.id(), toUserId, m.addedBy(), false,
                            m.createdAt(), now)));
            moved++;
            log.info("handover agent {} from {} to {} ({})", agent.id(), fromUserId, toUserId,
                    agent.isSuper() ? "demoted SuperAgent" : "standard");
        }
        // Leaving person's memberships on others' agents: deactivate.
        for (String agentId : members.agentsOf(fromUserId)) {
            members.members(agentId).stream()
                    .filter(m -> m.username().equals(fromUserId) && m.active())
                    .findFirst()
                    .ifPresent(m -> members.save(new AgentMember(agentId, fromUserId, m.addedBy(), false,
                            m.createdAt(), now)));
        }
        return moved;
    }
}
