package com.superagent.agent.memory;

import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.provider.CredentialService;
import com.superagent.agent.log.AgentLogService;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentSessionState;
import com.superagent.core.agent.AgentSessionStateStore;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.chat.AgentEventSink;
import com.superagent.core.chat.AgentRunRequest;
import com.superagent.core.chat.AgentRunner;
import com.superagent.core.chat.AgentType;
import com.superagent.core.chat.Cancellation;
import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.ChatSession;
import com.superagent.core.chat.ChatStore;
import com.superagent.core.chat.SessionStatus;
import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeHit;
import com.superagent.core.knowledge.KnowledgeIndex;
import com.superagent.core.knowledge.KnowledgeSearch;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.memory.MemoryEvent;
import com.superagent.core.memory.MemoryEventStore;
import com.superagent.core.memory.MemoryFact;
import com.superagent.core.memory.MemoryFactStore;
import com.superagent.core.memory.MemoryRanker;
import com.superagent.core.memory.MemorySourceAccess;
import com.superagent.core.memory.MemoryScope;
import com.superagent.core.memory.MemorySummary;
import com.superagent.core.memory.MemorySummaryStore;
import com.superagent.core.memory.TaskMemoryHook;
import com.superagent.core.task.TaskAgentStore;
import com.superagent.platform.provider.ProviderService;
import com.superagent.platform.settings.SettingsService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Agents' long-term memory: facts one line each, plus a summary rendered from them and injected into a fresh
 * session. Its owner sees and edits both (members may read); the agent writes facts itself through memory_write. A
 * background job ({@link AgentMemoryLoop}) distils new conversation into facts with the cheapest usable model; facts
 * are indexed into the built-in knowledge base one by one, so memory_search finds one fact, not a slice of many.
 *
 * <p>Memory belongs to the agent, not to a session: it spans every session the agent has had, so it is what carries
 * over when a model change starts a new one. Also tracks the model of the agent's current session
 * ({@link #lastModel}).
 */
@Service
public class AgentMemoryService implements TaskMemoryHook {

    private static final Logger log = LoggerFactory.getLogger(AgentMemoryService.class);
    /** {@link #recordModel} key for "the CLI's own default model", so it isn't confused with "never recorded". */
    private static final String CLI_DEFAULT = "-";
    static final int MAX_FACTS = 2_000;

    private final AgentStore agents;
    private final ChatStore chats;
    private final AgentSessionStateStore sessions;
    private final MemoryFactStore factStore;
    private final MemorySummaryStore summaryStore;
    private final MemoryEventStore eventStore;
    private final ProviderService providers;
    private final SettingsService settings;
    private final AgentLogService runLog;
    private final Map<AgentType, AgentRunner> runners = new EnumMap<>(AgentType.class);

    private CredentialService credentials; // null in tests: runs use the server's environment
    private com.superagent.platform.provider.ManagedRunFactory managedRuns;
    private com.superagent.core.gateway.ModelRunLeaseService modelRunLeases;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCredentials(CredentialService credentials) {
        this.credentials = credentials;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setManagedRuns(com.superagent.platform.provider.ManagedRunFactory managedRuns) {
        this.managedRuns = managedRuns;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setModelRunLeases(com.superagent.core.gateway.ModelRunLeaseService modelRunLeases) {
        this.modelRunLeases = modelRunLeases;
    }
    private final int minMessages;
    private final Duration settle;
    private final Duration idle;
    private final int perTick;
    private final ZoneId zone;
    /** agentId → don't retry before; a failed run backs off instead of burning the model every tick. */
    private final Map<String, Instant> backoff = new ConcurrentHashMap<>();
    /** Agents being distilled right now, so the periodic job and an on-demand run never overlap. */
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private final ExecutorService soon = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "agent-memory-now");
        t.setDaemon(true);
        return t;
    });
    private final int failureLimit;
    /** How many characters of the latest conversation a new session reads verbatim. */
    private final int recentMessages;
    /** Automatic injection of the most relevant facts for the message at hand: off until its use is worth it. */
    @Value("${superagent.memory.auto-inject:false}")
    boolean autoInject;
    @Value("${superagent.memory.auto-inject-facts:10}")
    int autoInjectFacts = 10;
    @Value("${superagent.memory.auto-inject-chars:1500}")
    int autoInjectChars = 1500;
    /** Retention: a superseded or deleted fact goes after this; a fact nobody ever used goes after this. */
    @Value("${superagent.memory.inactive-retention-days:90}")
    int inactiveRetentionDays = 90;
    @Value("${superagent.memory.unused-retention-days:180}")
    int unusedRetentionDays = 180;
    private com.superagent.files.FileService files; // null in tests: no files carried over

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setFiles(com.superagent.files.FileService files) {
        this.files = files;
    }

    private com.superagent.platform.memory.CompanyMemoryService companyMemory; // null in tests: no company memory

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCompanyMemory(com.superagent.platform.memory.CompanyMemoryService companyMemory) {
        this.companyMemory = companyMemory;
    }

    private TaskAgentStore taskAgents; // null in tests: task memory isn't promoted

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTaskAgents(TaskAgentStore taskAgents) {
        this.taskAgents = taskAgents;
    }

    private MemorySourceAccess sourceAccess = MemorySourceAccess.OPEN; // who may see what a fact came from

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSourceAccess(MemorySourceAccess sourceAccess) {
        this.sourceAccess = sourceAccess;
    }

    private KnowledgeIndex knowledgeIndex; // null without the knowledge module: facts then aren't searchable by index
    private KnowledgeSearch knowledgeSearch; // null without it too: memory_search then reads the fact table

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setKnowledgeIndex(KnowledgeIndex knowledgeIndex) {
        this.knowledgeIndex = knowledgeIndex;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setKnowledgeSearch(KnowledgeSearch knowledgeSearch) {
        this.knowledgeSearch = knowledgeSearch;
    }

    /** How many of the agent's files a new session is told about, and how much of the newest text ones it reads. */
    private static final int CARRIED_FILES = 20;
    private static final int EXCERPTED_FILES = 1; // the rest are listed by path: the agent reads what it needs
    private static final int EXCERPT_CHARS = 6_000;

    public AgentMemoryService(AgentStore agents, ChatStore chats, AgentSessionStateStore sessions,
                              MemoryFactStore factStore, MemorySummaryStore summaryStore, MemoryEventStore eventStore,
                              ProviderService providers, SettingsService settings, List<AgentRunner> agentRunners,
                              @Value("${superagent.memory.min-messages:10}") int minMessages,
                              @Value("${superagent.memory.settle-minutes:2}") long settleMinutes,
                              @Value("${superagent.memory.idle-minutes:30}") long idleMinutes,
                              @Value("${superagent.memory.agents-per-tick:3}") int perTick,
                              @Value("${superagent.memory.timezone:Asia/Shanghai}") String timezone,
                              @Value("${superagent.agent.session-failure-limit:10}") int failureLimit,
                              @Value("${superagent.memory.carry-chars:20000}") int recentMessages,
                              AgentLogService runLog) {
        this.agents = agents;
        this.chats = chats;
        this.sessions = sessions;
        this.factStore = factStore;
        this.summaryStore = summaryStore;
        this.eventStore = eventStore;
        this.providers = providers;
        this.settings = settings;
        for (AgentRunner r : agentRunners) {
            runners.put(r.type(), r);
        }
        this.minMessages = Math.max(1, minMessages);
        this.settle = Duration.ofMinutes(Math.max(0, settleMinutes));
        this.idle = Duration.ofMinutes(Math.max(settleMinutes, idleMinutes));
        this.perTick = Math.max(1, perTick);
        this.zone = ZoneId.of(timezone);
        this.failureLimit = Math.max(1, failureLimit);
        this.recentMessages = Math.max(0, recentMessages);
        this.runLog = runLog;
    }

    // --- reading, for a fresh session ---

    /**
     * What a fresh session starts from: the memory summary, the latest conversation verbatim (as much as the budget
     * holds, whole messages first), and the agent's files: what it made lately, the newest text ones read in part.
     * Most of what earlier work came to lives in those files, listed as far as {@code user} (who the turn is for) may see
     * them. Messages in {@code exclude} (the one being sent now) are left out. Null when there is nothing at all.
     */
    public String context(Agent agent, Collection<String> exclude, String user) {
        String memory = read(agent);
        List<ChatMessage> all = messages(agent.id()).stream()
                .filter(m -> exclude == null || !exclude.contains(m.id())).toList();
        String transcript = all.isEmpty() ? "" : AgentMemoryRules.carryOver(all, zone, recentMessages);
        String madeFiles = filesSection(agent, user);
        java.util.List<String> parts = new java.util.ArrayList<>();
        String common = companySummary(user);
        if (common != null) {
            parts.add(common);
        }
        if (memory != null && !memory.isBlank()) {
            parts.add(memory.strip());
        }
        String related = relatedSection(agent, user, focusOf(agent.id(), exclude), memory);
        if (related != null) {
            parts.add(related);
        }
        if (!transcript.isBlank()) {
            parts.add("## 最近的对话（原文，从较早到最新；更早的对话用 chat_history_search / chat_history_read 查）\n" + transcript);
        }
        if (madeFiles != null) {
            parts.add(madeFiles);
        }
        return parts.isEmpty() ? null : String.join("\n\n", parts);
    }

    /**
     * What was said in the agent's conversation, in its other sessions, since {@code session}'s last turn: the part its
     * CLI never saw. A shared agent's members each go on in a session on their own computer, so when one comes back the
     * others' exchanges in between ride along with their message. Null when there were none.
     */
    public String missedSince(ChatSession session, java.util.function.Function<String, String> nameOf) {
        if (session.agentId() == null || session.updatedAt() == null) {
            return null;
        }
        Instant since = session.updatedAt();
        List<ChatMessage> missed = chats.listSessionsByAgent(session.agentId()).stream()
                .filter(s -> s.status() != SessionStatus.DELETED && !s.id().equals(session.id())
                        && s.updatedAt() != null && s.updatedAt().isAfter(since))
                .flatMap(s -> chats.listMessages(s.id()).stream())
                .filter(m -> m.createdAt().isAfter(since))
                .sorted(Comparator.comparing(ChatMessage::createdAt))
                // Several people speak here: each message says who.
                .map(m -> m.author() == null || m.content() == null ? m : new ChatMessage(m.id(), m.sessionId(), m.role(),
                        "[" + nameOf.apply(m.author()) + "]：" + m.content(), m.createdAt(), m.author()))
                .toList();
        String transcript = missed.isEmpty() ? "" : AgentMemoryRules.carryOver(missed, zone, recentMessages);
        return transcript.isBlank() ? null
                : "## 你上次回复之后，这段对话里还有这些往来（原文，从早到晚；它们跑在别人的会话里，你还没看到）\n"
                        + transcript + "\n\n## 现在这条消息\n";
    }

    /** Small startup context for interactive chats; full history/files remain available through scoped tools. */
    public String chatContext(Agent agent, Collection<String> exclude, String user) {
        String remembered = chatMemory(agent);
        List<ChatMessage> recent = messages(agent.id()).stream()
                .filter(m -> exclude == null || !exclude.contains(m.id())).toList();
        String transcript = AgentMemoryRules.chatCarryOver(recent, zone, Math.min(recentMessages, 2000));
        String related = relatedSection(agent, user, focusOf(agent.id(), exclude), remembered);
        StringBuilder out = new StringBuilder();
        String common = companySummary(user);
        if (common != null) {
            out.append(common);
        }
        if (remembered != null) {
            out.append(out.isEmpty() ? "" : "\n\n").append(remembered);
        }
        if (related != null) {
            out.append(out.isEmpty() ? "" : "\n\n").append(related);
        }
        if (!transcript.isBlank()) {
            out.append(out.isEmpty() ? "" : "\n\n")
                    .append("## 最近对话（节选；完整内容用 chat_history_search / chat_history_read 查询）\n").append(transcript);
        }
        return out.isEmpty() ? null : out.toString();
    }

    /** The newest of the messages left out of the context: the one being sent now, which the injection reads. */
    private String focusOf(String agentId, Collection<String> exclude) {
        if (exclude == null || exclude.isEmpty()) {
            return null;
        }
        return messages(agentId).stream()
                .filter(m -> exclude.contains(m.id()))
                .map(ChatMessage::content)
                .filter(c -> c != null && !c.isBlank())
                .reduce((older, newer) -> newer)
                .orElse(null);
    }

    /** Facts closest to what is being asked, when automatic injection is on; null when there is none to add. */
    private String relatedSection(Agent agent, String user, String focus, String summary) {
        if (!autoInject || focus == null || focus.isBlank()) {
            return null;
        }
        List<MemoryFact> picked = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int chars = 0;
        for (KnowledgeHit hit : search(agent, user, focus, Math.max(1, autoInjectFacts) * 2)) {
            String id = factIdOf(hit.ref());
            if (id == null || !seen.add(id)) {
                continue;
            }
            MemoryFact fact = factStore.find(id).orElse(null);
            if (fact == null || fact.status() != MemoryFact.Status.ACTIVE) {
                continue;
            }
            if (summary != null && summary.contains(fact.text().strip())) {
                continue; // already injected with the summary
            }
            String common = companySummary(user);
            if (common != null && common.contains(fact.text().strip())) {
                continue; // already told to the agent with the company summary
            }
            String line = "- [" + fact.category() + "] " + fact.text().strip();
            if (picked.size() >= Math.max(1, autoInjectFacts) || chars + line.length() > Math.max(200, autoInjectChars)) {
                break;
            }
            picked.add(fact);
            chars += line.length();
        }
        if (picked.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder("## 相关记忆（和这次要处理的最相关的事实；摘要里已有的不再列，需要更多用 memory_search）\n");
        for (MemoryFact f : picked) {
            sb.append("- [").append(f.category()).append("] ").append(f.text().strip()).append('\n');
        }
        return sb.toString().stripTrailing();
    }

    public String chatMemory(Agent agent) {
        String text = read(agent);
        if (text == null || text.length() <= 3000) return text;
        int end = Character.isHighSurrogate(text.charAt(2999)) ? 2999 : 3000;
        return text.substring(0, end) + "\n（记忆节选；需要更多背景时通过记忆和历史查询工具读取。）";
    }

    /** The agent's files, newest first, and the start of the newest text ones: where its earlier work ended up. */
    private String filesSection(Agent agent, String user) {
        if (files == null || user == null) {
            return null;
        }
        List<com.superagent.core.file.WorkFile> made = files.recentForAgent(agent.id(), user, CARRIED_FILES);
        if (made.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder("## 你的文件（「文件」里这个 Agent 的目录，最近的在前）\n"
                + "之前任务和对话的成果大多在这些文件里。要用哪个，用 file_pull 按 id 取到工作区再读（文本也可以用 file_read 直接读）。\n");
        java.time.format.DateTimeFormatter stamp = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm");
        for (com.superagent.core.file.WorkFile f : made) {
            sb.append("- ").append(f.name()).append(" · id ").append(f.id()).append(" · ")
                    .append(stamp.format(f.updatedAt().atZone(zone))).append(" · ").append(originLabel(f))
                    .append(f.tags().isEmpty() ? "" : " · 标签 " + String.join("、", f.tags())).append('\n');
        }
        int shown = 0;
        for (com.superagent.core.file.WorkFile f : made) {
            if (shown >= EXCERPTED_FILES) {
                break;
            }
            String text = files.excerpt(f, user, EXCERPT_CHARS);
            if (text == null || text.isBlank()) {
                continue;
            }
            sb.append("\n### ").append(f.name()).append("（开头部分）\n").append(text.strip()).append('\n');
            shown++;
        }
        return sb.toString().stripTrailing();
    }

    private static String originLabel(com.superagent.core.file.WorkFile f) {
        return switch (f.origin() == null ? "" : f.origin()) {
            case com.superagent.core.file.WorkFile.ORIGIN_TASK -> "任务产出";
            case com.superagent.core.file.WorkFile.ORIGIN_CHAT -> "对话中保存";
            case com.superagent.core.file.WorkFile.ORIGIN_UPLOAD -> "用户上传";
            default -> "文件";
        };
    }

    // --- session health ---

    /**
     * Counts a failed turn against the agent's current session. Network-type failures don't count. Returns
     * true when the session has now failed {@code session-failure-limit} times in a row: the caller moves the
     * agent to a fresh session (and the count starts over).
     */
    public boolean recordFailure(Agent agent, String error) {
        if (SessionHealth.isTransient(error)) {
            return false;
        }
        AgentSessionState s = state(agent);
        int failures = s.sessionFailures() + 1;
        boolean giveUp = failures >= failureLimit;
        sessions.save(s.withSessionFailures(giveUp ? 0 : failures));
        if (giveUp) {
            log.warn("agent {}: session failed {} times in a row; moving to a fresh session", agent.id(), failures);
        }
        return giveUp;
    }

    /** Consecutive counted failures of the agent's current session. */
    public int failureCount(String agentId) {
        return sessions.find(agentId).map(AgentSessionState::sessionFailures).orElse(0);
    }

    public int failureLimit() {
        return failureLimit;
    }

    /** False for network-type errors, which never count against a session. */
    public boolean countsAgainstSession(String error) {
        return !SessionHealth.isTransient(error);
    }

    public void recordSuccess(Agent agent) {
        sessions.find(agent.id()).filter(s -> s.sessionFailures() > 0)
                .ifPresent(s -> sessions.save(s.withSessionFailures(0)));
    }

    // --- memory: reading ---

    /** The summary a fresh session is injected with, or null when nothing worth remembering has been written yet. */
    public String read(Agent agent) {
        return summaryStore.find(MemoryScope.AGENT, agent.id()).map(MemorySummary::text)
                .filter(s -> !s.isBlank()).orElse(null);
    }

    /** When the summary last changed, or null without one. */
    public Instant updatedAt(Agent agent) {
        return summaryStore.find(MemoryScope.AGENT, agent.id()).map(MemorySummary::updatedAt).orElse(null);
    }

    /** What every agent is told about the company; null when the company hasn't written anything. */
    private String companySummary(String user) {
        if (companyMemory == null || !companyMemory.canRead(user)) {
            return null; // the company's permissions keep it from this person (null user: no one to check)
        }
        String summary = companyMemory.summary();
        return summary == null || summary.isBlank() ? null : summary.strip();
    }

    /** The agent's active facts, most recently changed first. Unfiltered: distilling and the summary need them all. */
    public List<MemoryFact> facts(Agent agent) {
        return factStore.list(MemoryScope.AGENT, agent.id(), true);
    }

    /** What {@code reader} may see of them: a fact whose source they cannot see is left out. */
    public List<MemoryFact> facts(Agent agent, String reader) {
        return facts(agent).stream().filter(f -> sourceAccess.canRead(f.sourceRef(), reader)).toList();
    }

    /** True while a distilling run is going for the agent. */
    public boolean distilling(String agentId) {
        return inFlight.contains(agentId);
    }

    // --- memory: writing ---

    /** A person (the owner) adds a fact; the model may neither rewrite nor drop it later. */
    public MemoryFact addByPerson(Agent agent, String by, String category, String text) {
        return add(agent, by, category, text, null, true);
    }

    /** The agent writes a fact itself during a run for {@code by}; where it came from is recorded. */
    public MemoryFact addByAgent(Agent agent, String by, String category, String text, String sourceRef) {
        return add(agent, by, category, text, sourceRef, false);
    }

    /** A person's edit; the fact becomes theirs. */
    public MemoryFact updateByPerson(Agent agent, String by, String factId, String category, String text) {
        MemoryFact now = fact(agent, factId);
        String cat = MemorySections.category(category == null ? now.category() : category);
        String body = clean(text);
        MemoryFact next = now.withText(cat, body, by, Instant.now()).withPinned(true, by, Instant.now());
        save(agent, next, MemoryEvent.Action.UPDATE, now.text(), by, null);
        regenerateSummary(agent);
        runLog.info(agent, AgentLogService.MEMORY, by + " 修改了记忆「" + cat + "」里的一条", body);
        return next;
    }

    /** A person deletes a fact (soft: it stays as history, its search copy goes). */
    public void deleteByPerson(Agent agent, String by, String factId) {
        MemoryFact now = fact(agent, factId);
        save(agent, now.withStatus(MemoryFact.Status.DELETED, by, Instant.now()), MemoryEvent.Action.DELETE,
                now.text(), by, null);
        regenerateSummary(agent);
        runLog.info(agent, AgentLogService.MEMORY, by + " 删除了记忆「" + now.category() + "」里的一条", now.text());
    }

    private MemoryFact add(Agent agent, String by, String category, String text, String sourceRef, boolean pinned) {
        String cat = MemorySections.category(category);
        if (cat.length() > AgentMemoryRules.MAX_CATEGORY_CHARS) {
            throw new IllegalArgumentException("类别名最多 " + AgentMemoryRules.MAX_CATEGORY_CHARS + " 个字");
        }
        String body = clean(text);
        synchronized (lock(agent.id())) {
            if (factStore.countActive(MemoryScope.AGENT, agent.id()) >= MAX_FACTS) {
                throw new IllegalStateException("记忆已满（" + MAX_FACTS + " 条），请先删掉一些");
            }
            MemoryFact fact = new MemoryFact(UUID.randomUUID().toString(), MemoryScope.AGENT, agent.id(), cat, body,
                    MemoryFact.Status.ACTIVE, sourceRef, pinned ? 1.0 : 0.7, pinned, by, null, Instant.now(),
                    Instant.now(), null, 0);
            save(agent, fact, MemoryEvent.Action.ADD, null, by, null);
            regenerateSummary(agent);
            runLog.info(agent, AgentLogService.MEMORY, (pinned ? by + " 记了一条" : agent.name() + " 记了一条")
                    + "（「" + cat + "」，代表 " + by + "）", body);
            return fact;
        }
    }

    private MemoryFact fact(Agent agent, String factId) {
        return factStore.find(factId)
                .filter(f -> f.scope() == MemoryScope.AGENT && f.scopeId().equals(agent.id())
                        && f.status() != MemoryFact.Status.DELETED)
                .orElseThrow(() -> new com.superagent.core.error.NotFoundException("记忆条目不存在"));
    }

    private static String clean(String text) {
        String body = text == null ? "" : text.strip();
        if (body.isEmpty()) {
            throw new IllegalArgumentException("请填写要记下的内容");
        }
        if (body.length() > AgentMemoryRules.MAX_FACT_CHARS) {
            throw new IllegalArgumentException("一条记忆最多 " + AgentMemoryRules.MAX_FACT_CHARS + " 字");
        }
        return body;
    }

    /** Stores the fact, indexes it (or drops its copy), and records what happened. */
    private void save(Agent agent, MemoryFact fact, MemoryEvent.Action action, String before, String actor, String reason) {
        factStore.save(fact);
        if (fact.status() == MemoryFact.Status.ACTIVE) {
            index(agent, fact);
        } else {
            unindex(fact.id());
        }
        eventStore.append(new MemoryEvent(UUID.randomUUID().toString(), MemoryScope.AGENT, agent.id(), fact.id(),
                action, before, fact.text(), actor, reason, Instant.now()));
    }

    /** The summary always follows the facts: rendered again after every change, gone when no fact is left. */
    void regenerateSummary(Agent agent) {
        List<MemoryFact> active = factStore.list(MemoryScope.AGENT, agent.id(), true);
        if (active.isEmpty()) {
            summaryStore.delete(MemoryScope.AGENT, agent.id());
            return;
        }
        summaryStore.save(new MemorySummary(MemoryScope.AGENT, agent.id(),
                MemoryRanker.render(agent.name() + " 的记忆", active), Instant.now()));
    }

    private void index(Agent agent, MemoryFact fact) {
        index(agent, agent.owner(), fact);
    }

    /** The search copy names {@code owner}: on handover the facts must move to the new owner, not stay with the old. */
    private void index(Agent agent, String owner, MemoryFact fact) {
        if (knowledgeIndex == null) {
            return;
        }
        try {
            // One piece per fact: the hit's place is its category, not a slice of a document.
            knowledgeIndex.changedPieces(KnowledgeSearchQuery.MEMORY_FACT, fact.id(),
                    agent.name() + " 的记忆", List.of(new KnowledgeIndex.Piece(fact.category(), fact.text())),
                    owner, agent.id(), null, fact.updatedAt());
        } catch (RuntimeException e) {
            // The fact itself is saved; only its search copy is behind, and the next write or restart rebuilds it.
            log.warn("memory fact {} of agent {} not indexed: {}", fact.id(), agent.id(), e.getMessage());
        }
    }

    private void unindex(String factId) {
        if (knowledgeIndex == null) {
            return;
        }
        try {
            knowledgeIndex.removed(KnowledgeSearchQuery.MEMORY_FACT, factId);
        } catch (RuntimeException e) {
            log.warn("memory fact {} not removed from the index: {}", factId, e.getMessage());
        }
    }

    /**
     * memory_search: the knowledge index when the module is there (keyword + vector over the facts), otherwise the
     * fact table's own text search. Either way only this agent's active facts.
     */
    public List<KnowledgeHit> search(Agent agent, String user, String query, int limit) {
        List<KnowledgeHit> hits = knowledgeSearch != null
                ? knowledgeSearch.search(KnowledgeSearchQuery.ownMemory(query, user, agent.id(), limit)).hits().stream()
                        .filter(h -> sourceVisible(h, user)).toList()
                : factStore.search(MemoryScope.AGENT, agent.id(), query, limit).stream()
                        .filter(f -> sourceAccess.canRead(f.sourceRef(), user))
                        // Same ref shape as the indexed path, so both look alike to a reader and to the source filter.
                        .map(f -> new KnowledgeHit(KnowledgeBase.BUILTIN_ID, "内置", KnowledgeSearchQuery.MEMORY_FACT,
                                KnowledgeSearchQuery.MEMORY_FACT + ":" + f.id() + "#0", agent.name() + " 的记忆",
                                f.category(), f.text(), null, f.updatedAt(), 1.0))
                        .toList();
        // What gets used is what is worth keeping: the counters drive the cleanup and show in the drawer.
        Instant now = Instant.now();
        hits.forEach(h -> {
            String id = factIdOf(h.ref());
            if (id != null) {
                factStore.used(id, now);
            }
        });
        List<KnowledgeHit> common = companyHits(user, query, limit, now);
        if (common.isEmpty()) {
            return hits;
        }
        // Company facts take at most half of the budget (and never more than four), and the agent's own keep the rest.
        int allowance = Math.min(common.size(), Math.min(4, Math.max(1, limit / 2)));
        java.util.List<KnowledgeHit> out = new java.util.ArrayList<>(
                hits.stream().limit(Math.max(1, limit - allowance)).toList());
        int remaining = Math.max(0, limit - out.size()); // the limit holds even when the agent has few hits
        out.addAll(common.subList(0, Math.min(remaining, common.size())));
        return out;
    }

    /** The company's facts matching the query, labelled as such; empty without a company in context. */
    private List<KnowledgeHit> companyHits(String user, String query, int limit, Instant now) {
        String companyId = TenantContext.current().orElse(null);
        if (companyId == null || companyMemory == null || !companyMemory.canRead(user)) {
            return List.of();
        }
        return factStore.search(MemoryScope.COMPANY, companyId, query, Math.min(4, Math.max(1, limit / 2))).stream()
                .filter(f -> sourceAccess.canRead(f.sourceRef(), user))
                .map(f -> {
                    factStore.used(f.id(), now);
                    return new KnowledgeHit(KnowledgeBase.BUILTIN_ID, "内置", KnowledgeSearchQuery.MEMORY_FACT,
                            KnowledgeSearchQuery.MEMORY_FACT + ":" + f.id() + "#0", "公司记忆", f.category(),
                            f.text(), null, f.updatedAt(), 1.0);
                })
                .toList();
    }

    /** A hit is shown only when its fact is still there and its source is visible to {@code reader}. */
    private boolean sourceVisible(KnowledgeHit hit, String reader) {
        String factId = factIdOf(hit.ref());
        return factId != null && factStore.find(factId)
                .map(f -> sourceAccess.canRead(f.sourceRef(), reader)).orElse(false);
    }

    /** "memory_fact:<factId>#<seq>" → the fact id. */
    private static String factIdOf(String ref) {
        String prefix = KnowledgeSearchQuery.MEMORY_FACT + ":";
        if (ref == null || !ref.startsWith(prefix)) {
            return null;
        }
        String rest = ref.substring(prefix.length());
        int hash = rest.indexOf('#');
        return hash < 0 ? rest : rest.substring(0, hash);
    }

    // --- task memory ---

    /** A fact about the running task, written by the agent for the run's person; task participants can read it. */
    public MemoryFact addTaskFact(Agent agent, String taskId, String by, String category, String text, String sourceRef) {
        if (taskId == null || taskId.isBlank()) {
            throw new IllegalArgumentException("这条任务记忆没有所属任务");
        }
        String cat = MemorySections.category(category);
        if (cat.length() > AgentMemoryRules.MAX_CATEGORY_CHARS) {
            throw new IllegalArgumentException("类别名最多 " + AgentMemoryRules.MAX_CATEGORY_CHARS + " 个字");
        }
        String body = clean(text);
        Instant now = Instant.now();
        MemoryFact fact = new MemoryFact(UUID.randomUUID().toString(), MemoryScope.TASK, taskId, cat, body,
                MemoryFact.Status.ACTIVE, sourceRef, 0.7, false, by, null, now, now, null, 0);
        factStore.save(fact);
        indexTask(agent, fact); // the run's agent finds it with memory_search while the task runs
        eventStore.append(new MemoryEvent(UUID.randomUUID().toString(), MemoryScope.TASK, taskId, fact.id(),
                MemoryEvent.Action.ADD, null, body, by, null, now));
        runLog.info(agent, AgentLogService.MEMORY, agent.name() + " 记了一条任务记忆（「" + cat + "」，代表 " + by + "）", body);
        return fact;
    }

    /** Everything the task remembers, promoted or not. */
    public List<MemoryFact> taskFacts(String taskId) {
        return factStore.list(MemoryScope.TASK, taskId, false);
    }

    /** The task is done: durable facts move into the memory of the agent that ran it; the rest stay as the task's. */
    @Override
    public void taskFinished(String taskId) {
        if (taskAgents == null || taskId == null) {
            return;
        }
        String agentId = taskAgents.agentOf(taskId).orElse(null);
        if (agentId == null) {
            return;
        }
        Agent agent = agents.find(agentId).filter(a -> a.status() != AgentStatus.DELETED).orElse(null);
        if (agent == null) {
            return;
        }
        List<MemoryFact> durable = factStore.list(MemoryScope.TASK, taskId, true).stream()
                .filter(f -> !TASK_ONLY.contains(f.category())).toList();
        if (durable.isEmpty()) {
            return;
        }
        synchronized (lock(agent.id())) {
            int active = factStore.countActive(MemoryScope.AGENT, agent.id());
            for (MemoryFact f : durable) {
                if (active < MAX_FACTS && factStore.list(MemoryScope.AGENT, agent.id(), true).stream()
                        .noneMatch(m -> m.text().equalsIgnoreCase(f.text()))) {
                    Instant now = Instant.now();
                    MemoryFact promoted = new MemoryFact(UUID.randomUUID().toString(), MemoryScope.AGENT, agent.id(),
                            f.category(), f.text(), MemoryFact.Status.ACTIVE, f.sourceRef(), f.confidence(), f.pinned(),
                            f.createdBy(), agent.id(), now, now, null, 0);
                    save(agent, promoted, MemoryEvent.Action.PROMOTE, null, agent.id(), "task:" + taskId);
                    active++;
                }
                save(agent, f.withStatus(MemoryFact.Status.SUPERSEDED, agent.id(), Instant.now()),
                        MemoryEvent.Action.PROMOTE, f.text(), agent.id(), "task:" + taskId);
                unindex(f.id());
                eventStore.append(new MemoryEvent(UUID.randomUUID().toString(), MemoryScope.TASK, taskId, f.id(),
                        MemoryEvent.Action.PROMOTE, f.text(), f.text(), agent.id(), "promoted to agent", Instant.now()));
            }
            regenerateSummary(agent);
        }
        runLog.info(agent, AgentLogService.MEMORY,
                "任务结束：把 " + durable.size() + " 条任务记忆晋升到 " + agent.name() + " 的记忆", null);
    }

    /** Categories that describe one task's current state, never carried over to later work. */
    private static final java.util.Set<String> TASK_ONLY = java.util.Set.of("进行中与待办", "任务上下文");

    /** Drops task facts nobody touched for {@code days}; returns how many went. */
    public int cleanupTaskFacts(Duration age) {
        List<MemoryFact> stale = factStore.stale(MemoryScope.TASK, Instant.now().minus(age), 200);
        for (MemoryFact f : stale) {
            unindex(f.id());
            factStore.delete(f.id());
        }
        return stale.size();
    }

    private void indexTask(Agent agent, MemoryFact fact) {
        if (knowledgeIndex == null) {
            return;
        }
        try {
            knowledgeIndex.changedPieces(KnowledgeSearchQuery.MEMORY_FACT, fact.id(), agent.name() + " 的任务记忆",
                    List.of(new KnowledgeIndex.Piece(fact.category(), fact.text())), agent.owner(), agent.id(), null,
                    fact.updatedAt());
        } catch (RuntimeException e) {
            log.warn("task memory fact {} not indexed: {}", fact.id(), e.getMessage());
        }
    }

    // --- forgetting ---

    /** Employee handover: the facts stay, but their search copies name the new owner. */
    public void transferOwner(Agent agent, String newOwner) {
        if (agent == null || newOwner == null) {
            return;
        }
        factStore.list(MemoryScope.AGENT, agent.id(), true).forEach(f -> index(agent, newOwner, f));
    }

    /** Deletes everything the agent remembers (when the agent itself is deleted). */
    public void forget(Agent agent) {
        synchronized (lock(agent.id())) {
            for (MemoryFact f : factStore.list(MemoryScope.AGENT, agent.id(), false)) {
                unindex(f.id());
                factStore.delete(f.id());
            }
            summaryStore.delete(MemoryScope.AGENT, agent.id());
            sessions.delete(agent.id());
        }
        backoff.remove(agent.id());
    }

    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    private Object lock(String agentId) {
        return locks.computeIfAbsent(agentId, k -> new Object());
    }

    /** Distils now whatever isn't in memory yet; false when there's nothing new or a run is already going. */
    public boolean distillNow(Agent agent) {
        if (undistilled(agent).isEmpty() || inFlight.contains(agent.id())) {
            return false;
        }
        consolidateSoon(agent);
        return true;
    }

    // --- the model of the current session ---

    /** The model the agent's current session talks to (null = unknown: never recorded). */
    public String lastModel(String agentId) {
        return sessions.find(agentId).map(AgentSessionState::lastModel).map(m -> CLI_DEFAULT.equals(m) ? "" : m)
                .orElse(null);
    }

    public void recordModel(Agent agent, String model) {
        String key = model == null || model.isBlank() ? CLI_DEFAULT : model;
        AgentSessionState s = state(agent);
        if (!key.equals(s.lastModel())) {
            sessions.save(s.withLastModel(key));
        }
    }

    /** True when {@code model} differs from the model the current session was started with. */
    public boolean modelChanged(String agentId, String model) {
        String last = lastModel(agentId);
        return last != null && !last.equals(model == null ? "" : model);
    }

    // --- retention ---

    /**
     * Drops what no longer earns its keep: superseded and deleted facts past their retention, and model-written agent
     * facts nobody ever used and nobody touched for a long time. Person-written facts are never dropped here.
     * Returns the number dropped and how many agents' summaries were regenerated.
     */
    int[] cleanup() {
        int dropped = 0;
        Instant inactive = Instant.now().minus(Duration.ofDays(Math.max(1, inactiveRetentionDays)));
        for (MemoryFact f : factStore.inactiveBefore(inactive, 500)) {
            unindex(f.id());
            factStore.delete(f.id());
            dropped++;
        }
        Instant unused = Instant.now().minus(Duration.ofDays(Math.max(1, unusedRetentionDays)));
        java.util.Set<String> touched = new java.util.HashSet<>();
        for (MemoryFact f : factStore.stale(MemoryScope.AGENT, unused, 200)) {
            if (f.status() != MemoryFact.Status.ACTIVE || f.pinned() || f.lastUsedAt() != null) {
                continue;
            }
            unindex(f.id());
            factStore.delete(f.id());
            touched.add(f.scopeId());
            dropped++;
        }
        int regenerated = 0;
        if (agents != null) {
            for (String agentId : touched) {
                Agent agent = agents.find(agentId).orElse(null);
                if (agent != null) {
                    regenerateSummary(agent);
                    regenerated++;
                }
            }
        }
        return new int[]{dropped, regenerated};
    }

    // --- distilling (driven by AgentMemoryLoop) ---

    /** Distils memory for agents whose conversation has settled; at most {@code agents-per-tick} per call. */
    int consolidateDue(Instant now) {
        int done = 0;
        for (Agent agent : agents.list()) {
            if (done >= perTick) {
                break;
            }
            if (agent.status() == AgentStatus.DELETED || agent.owner() == null
                    || backoff.getOrDefault(agent.id(), Instant.MIN).isAfter(now)) {
                continue;
            }
            List<ChatMessage> fresh = undistilled(agent);
            if (!AgentMemoryRules.due(fresh, now, minMessages, settle, idle) || !inFlight.add(agent.id())) {
                continue;
            }
            try {
                consolidate(agent, fresh);
            } finally {
                inFlight.remove(agent.id());
            }
            done++;
        }
        return done;
    }

    /**
     * Distils whatever isn't in memory yet, now and in the background, without waiting for the usual
     * thresholds — called when the agent moves to a fresh session.
     */
    public void consolidateSoon(Agent agent) {
        soon.execute(TenantContext.wrap(() -> {
            List<ChatMessage> fresh = undistilled(agent);
            if (fresh.isEmpty() || !inFlight.add(agent.id())) {
                return;
            }
            try {
                consolidate(agent, fresh);
            } catch (RuntimeException e) {
                log.warn("on-demand memory run for agent {} failed: {}", agent.id(), e.getMessage());
            } finally {
                inFlight.remove(agent.id());
            }
        }));
    }

    private List<ChatMessage> undistilled(Agent agent) {
        Instant cursor = sessions.find(agent.id()).map(AgentSessionState::summarizedUntil).orElse(null);
        return messages(agent.id()).stream().filter(m -> cursor == null || m.createdAt().isAfter(cursor)).toList();
    }

    void consolidate(Agent agent, List<ChatMessage> fresh) {
        Instant until = fresh.get(fresh.size() - 1).createdAt();
        String answer;
        try {
            answer = summarize(agent, AgentMemoryRules.factsPrompt(agent.name(), facts(agent),
                    AgentMemoryRules.transcript(fresh, zone)));
        } catch (NoMemoryModel e) {
            log.info("memory of agent {} skipped: {}", agent.id(), e.getMessage());
            runLog.warn(agent, AgentLogService.MEMORY, "本次记忆整理已跳过", e.getMessage());
            backoff.put(agent.id(), Instant.now().plus(idle));
            return;
        } catch (RuntimeException e) {
            log.warn("memory run for agent {} failed, retrying later: {}", agent.id(), e.getMessage());
            runLog.warn(agent, AgentLogService.MEMORY, "记忆沉淀失败，稍后重试", e.getMessage());
            backoff.put(agent.id(), Instant.now().plus(idle));
            return;
        }
        List<AgentMemoryRules.Op> ops = AgentMemoryRules.parseOps(answer);
        if (ops == null) {
            // Never apply something that isn't a memory change; try again later.
            log.warn("memory run for agent {} answered off protocol; retrying later", agent.id());
            runLog.warn(agent, AgentLogService.MEMORY, "记忆整理没有得到可用的改动，未写入，稍后重试", null);
            backoff.put(agent.id(), Instant.now().plus(idle));
            return;
        }
        int[] changed = apply(agent, ops, "chat:" + fresh.get(0).sessionId());
        regenerateSummary(agent);
        if (changed[0] + changed[1] + changed[2] == 0) {
            log.info("memory of agent {}: nothing worth keeping in {} message(s)", agent.id(), fresh.size());
            runLog.info(agent, AgentLogService.MEMORY,
                    "沉淀了 " + fresh.size() + " 条消息：没有值得长期记住的内容，记忆未改动", null);
        } else {
            log.info("memory of agent {} changed from {} message(s)", agent.id(), fresh.size());
            runLog.info(agent, AgentLogService.MEMORY, "记忆已整理（新增 " + changed[0] + "、改写 " + changed[1]
                    + "、删除 " + changed[2] + " 条，来自 " + fresh.size() + " 条消息）", null);
        }
        sessions.save(state(agent).summarizedTo(until));
        backoff.remove(agent.id());
    }

    /** Applies the model's changes, skipping anything a person pinned; returns added, updated, deleted. */
    private int[] apply(Agent agent, List<AgentMemoryRules.Op> ops, String sourceRef) {
        int added = 0;
        int updated = 0;
        int deleted = 0;
        int active = factStore.countActive(MemoryScope.AGENT, agent.id());
        for (AgentMemoryRules.Op op : ops) {
            Instant now = Instant.now();
            switch (op.kind()) {
                case ADD -> {
                    if (active >= MAX_FACTS) {
                        continue;
                    }
                    String body = op.text() == null ? "" : op.text().strip();
                    if (body.isEmpty()) {
                        continue;
                    }
                    if (body.length() > AgentMemoryRules.MAX_FACT_CHARS) {
                        body = body.substring(0, AgentMemoryRules.MAX_FACT_CHARS);
                    }
                    MemoryFact fact = new MemoryFact(UUID.randomUUID().toString(), MemoryScope.AGENT, agent.id(),
                            MemorySections.category(op.category()), body, MemoryFact.Status.ACTIVE, sourceRef, 0.7,
                            false, "model", null, now, now, null, 0);
                    save(agent, fact, MemoryEvent.Action.ADD, null, "model", "distilled");
                    active++;
                    added++;
                }
                case UPDATE -> {
                    MemoryFact old = distillable(agent, op.factId());
                    if (old == null || op.text() == null || op.text().isBlank()) {
                        continue;
                    }
                    String body = op.text().strip();
                    if (body.length() > AgentMemoryRules.MAX_FACT_CHARS) {
                        body = body.substring(0, AgentMemoryRules.MAX_FACT_CHARS);
                    }
                    MemoryFact next = old.withText(MemorySections.category(op.category()), body, "model", now);
                    save(agent, next, MemoryEvent.Action.UPDATE, old.text(), "model", "distilled");
                    updated++;
                }
                case DELETE -> {
                    MemoryFact old = distillable(agent, op.factId());
                    if (old == null) {
                        continue;
                    }
                    save(agent, old.withStatus(MemoryFact.Status.DELETED, "model", now), MemoryEvent.Action.DELETE,
                            old.text(), "model", "distilled");
                    deleted++;
                }
            }
        }
        return new int[]{added, updated, deleted};
    }

    /** The fact the model may change: an active, model-written fact of this agent (a person's is never touched). */
    private MemoryFact distillable(Agent agent, String factId) {
        if (factId == null) {
            return null;
        }
        return factStore.find(factId)
                .filter(f -> f.scope() == MemoryScope.AGENT && f.scopeId().equals(agent.id())
                        && f.status() == MemoryFact.Status.ACTIVE && !f.pinned())
                .orElse(null);
    }

    private com.superagent.core.usage.UsageRecorder usage; // null in tests: tokens aren't kept

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setUsageRecorder(com.superagent.core.usage.UsageRecorder usage) {
        this.usage = usage;
    }

    private com.superagent.core.provider.ModelRouter modelRouter; // null in tests: the default model

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setModelRouter(com.superagent.core.provider.ModelRouter modelRouter) {
        this.modelRouter = modelRouter;
    }

    private com.superagent.core.worker.CliMachines machines; // null: runs with no workspace use this server's temp directory

    /** Which machine a run with no workspace of its own goes to (absent: this server, as always). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMachines(com.superagent.core.worker.CliMachines machines) {
        this.machines = machines;
    }

    /** One run of the cheapest currently usable model, no tools, in a scratch directory. */
    String summarize(Agent agent, String prompt) {
        return runCheap(agent, prompt, com.superagent.core.usage.UsageContext.SOURCE_MEMORY, new Cancellation());
    }

    private String runCheap(Agent agent, String prompt, String source, Cancellation cancellation) {
        return runCheap(agent, prompt, source, cancellation, agent.owner(), null);
    }

    private String runCheap(Agent agent, String prompt, String source, Cancellation cancellation, String payerUserId,
                            String turnId) {
        var choice = memoryModel();
        String model = choice.model();
        AgentType type = choice.type();
        com.superagent.runtime.workspace.Scratch scratch;
        try {
            // Where the payer's runs of this agent go: on their own computer, their CLI's own sign-in and default model.
            scratch = com.superagent.runtime.workspace.Scratch.openFor(machines, payerUserId, agent.id(), type.cliName(),
                    "memory-", cli -> AgentRunner.onOwnSignIn(runners, cli));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        boolean own = scratch.ownComputer();
        if (own) {
            type = AgentType.fromString(scratch.cli());
            model = null;
        }
        AgentRunner runner = runners.get(type);
        if (runner == null) {
            scratch.close();
            throw new IllegalStateException("No runner for " + type);
        }
        StringBuilder text = new StringBuilder();
        AtomicReference<String> result = new AtomicReference<>();
        AtomicReference<String> error = new AtomicReference<>();
        AgentEventSink sink = event -> {
            switch (event.type()) {
                case TEXT -> text.append(event.payload());
                case RESULT -> result.set(event.payload());
                case ERROR -> error.set(event.payload());
                default -> { /* no tools here; nothing else to keep */ }
            }
        };
        com.superagent.core.gateway.ManagedRun managed = null;
        try {
            String cli = type.cliName();
            String tid = turnId == null || turnId.isBlank() ? "memory-" + UUID.randomUUID() : turnId;
            if (managedRuns != null && !own) {
                managed = managedRuns.open(cli, tid, payerUserId, model);
            }
            String managedRunId = managed != null && managed.managed() ? managed.credential().id() : null;
            AgentRunRequest request = new AgentRunRequest(UUID.randomUUID().toString(), null, scratch.workspace(), prompt,
                    model, List.of(), false, null, null, List.of(), null,
                    own ? null : managed != null ? managed.credential()
                            : (credentials == null ? null : credentials.current(cli, model).credential())).asTextOnly();
            com.superagent.core.usage.UsageContext context = new com.superagent.core.usage.UsageContext(payerUserId,
                    source, agent.id(), null, null, type.cliName(), managedRunId);
            runner.run(own ? request.onLocalAccount() : request,
                    com.superagent.core.usage.UsageRecorder.tap(usage, own ? context.onLocalAccount() : context, sink),
                    cancellation);
        } finally {
            if (managed != null) {
                managed.close(modelRunLeases);
            }
            scratch.close();
        }
        String out = result.get() != null ? result.get() : text.toString();
        if (out.isBlank() && error.get() != null) {
            throw new IllegalStateException(error.get());
        }
        return out;
    }

    private record MemoryModel(String model, AgentType type) { }

    private static final class NoMemoryModel extends RuntimeException {
        NoMemoryModel() { super("没有可用的模型及凭证；请启用可用模型，配置健康的 Key 或启用已登录的本地 Codex。"); }
    }

    private MemoryModel memoryModel() {
        var candidates = new java.util.LinkedHashSet<String>();
        if (modelRouter != null) {
            modelRouter.cheapest().map(com.superagent.core.provider.ModelRouter.ModelChoice::model).ifPresent(candidates::add);
            candidates.addAll(modelRouter.chatModels());
        }
        // In isolated deployments without a router, validate the configured default in exactly the same way.
        if (modelRouter == null && settings.agentDefaultModel() != null) candidates.add(settings.agentDefaultModel());
        for (String model : candidates) {
            if (model == null || model.isBlank()) continue;
            var cli = providers.cliFor(model);
            if (cli.isEmpty()) continue;
            AgentType type = AgentType.fromString(cli.get());
            if (!runners.containsKey(type)) continue;
            if (credentials != null) {
                if (!providers.canAuthenticate(cli.get())) continue;
                try {
                    var selected = credentials.current(cli.get(), model);
                    if (selected.credential() != null && !credentials.hasHealthyKey(cli.get())) continue;
                } catch (CredentialService.NoCompanyKeyException e) {
                    continue;
                }
            }
            return new MemoryModel(model, type);
        }
        throw new NoMemoryModel();
    }

    /** Every message of every session the agent has had, oldest first. */
    private List<ChatMessage> messages(String agentId) {
        return chats.listSessionsByAgent(agentId).stream()
                .filter(s -> s.status() != SessionStatus.DELETED)
                .map(ChatSession::id)
                .flatMap(id -> chats.listMessages(id).stream())
                .sorted(Comparator.comparing(ChatMessage::createdAt))
                .toList();
    }

    /** Rebuilds the search copy of every agent's facts in the current company (once at startup). */
    public int reindexAll() {
        if (knowledgeIndex == null) {
            return 0;
        }
        int n = 0;
        for (Agent agent : agents.list()) {
            if (agent.status() == AgentStatus.DELETED) {
                continue;
            }
            List<MemoryFact> active = factStore.list(MemoryScope.AGENT, agent.id(), true);
            if (!active.isEmpty()) {
                active.forEach(f -> index(agent, f));
                n++;
            }
        }
        return n;
    }

    private AgentSessionState state(Agent agent) {
        return sessions.find(agent.id()).orElseGet(() ->
                new AgentSessionState(agent.id(), null, null, 0, Instant.now()));
    }

    @PreDestroy
    void shutdown() {
        soon.shutdownNow();
    }
}
