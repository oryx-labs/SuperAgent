package com.superagent.worker.hub;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.worker.Worker;
import com.superagent.core.worker.WorkerStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The platform's Workers. A new one registers with the platform's registration token and is given its own credential;
 * it connects with that from then on. Only the platform operator's admins (the built-in company) manage them: they're
 * the platform's machines, not a company's.
 */
@Service
public class WorkerService {

    private static final Logger log = LoggerFactory.getLogger(WorkerService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    static final String CREDENTIAL = "lwk_";
    static final String REGISTRATION = "lwr_";
    /** An employee's long-lived token for their own computers (v0.4 §7). */
    static final String PERSONAL = "lwp_";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WorkerStore store;
    private final WorkerRegistry registry;
    private final String minVersion;
    private AuditRecorder audit; // null in tests: nothing to record

    public WorkerService(WorkerStore store, WorkerRegistry registry) {
        this(store, registry, "");
    }

    /** {@code minVersion}: the lowest Worker program version that may register (v0.4 §4); blank: any. */
    @org.springframework.beans.factory.annotation.Autowired
    public WorkerService(WorkerStore store, WorkerRegistry registry,
                         @org.springframework.beans.factory.annotation.Value("${superagent.worker.min-version:}") String minVersion) {
        this.store = store;
        this.registry = registry;
        this.minVersion = minVersion == null ? "" : minVersion.strip();
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    /** In what a Worker reported: its program's version; and why it was last refused (shown on the Workers page). */
    static final String VERSION = "version", REFUSED = "refused";

    /**
     * Why a Worker of {@code version} may not register: it's below the minimum. One that reports no version (from
     * before 1.9) or no number counts as below any minimum.
     */
    Optional<String> tooOld(String version) {
        if (minVersion.isEmpty() || Versions.compare(version, minVersion) >= 0) {
            return Optional.empty();
        }
        return Optional.of("Worker 版本 " + (version == null || version.isBlank() ? "未知" : version)
                + " 低于要求的最低版本 " + minVersion + "：请升级这台 Worker");
    }

    /** A known Worker refused (too old): what it reported and why, for the page; it stays as it was otherwise. */
    void refused(Worker w, String name, Map<String, Object> info, String version, String why) {
        Map<String, Object> noted = new LinkedHashMap<>(info);
        noted.put(REFUSED, why);
        store.registered(w.id(), name(name), isolation(info), capacity(info), version, json(noted), Instant.now());
    }

    /**
     * Who connects: a Worker by its credential, or (none yet) a new one with a registration token ({@code token}: which
     * one it is using), or an employee's computer with their long-lived token ({@code personal}: whose it becomes).
     */
    public record Caller(Worker known, com.superagent.core.worker.PersonalWorkerToken personal,
                         String registrationToken) {
        public Caller(Worker known) {
            this(known, null, null);
        }

        public boolean registering() {
            return known == null;
        }
    }

    private com.superagent.core.worker.PersonalWorkerTokenStore tokens; // null in tests: no personal Workers
    private PersonalWorkerSettings personal;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPersonal(com.superagent.core.worker.PersonalWorkerTokenStore tokens, PersonalWorkerSettings personal) {
        this.tokens = tokens;
        this.personal = personal;
    }

    /** A personal Worker token as its owner sees it: never the token itself. */
    public record PersonalTokenView(String id, String name, Instant createdAt, Instant lastUsedAt) {
        static PersonalTokenView of(com.superagent.core.worker.PersonalWorkerToken t) {
            return new PersonalTokenView(t.id(), t.name(), t.createdAt(), t.lastUsedAt());
        }
    }

    /** A new personal Worker token, and its plaintext: the only time it's seen (only its hash is kept). */
    public record NewPersonalToken(PersonalTokenView token, String secret) {
    }

    /** Employee {@code userId}'s personal Worker tokens in this company. */
    public List<PersonalTokenView> personalTokens(String userId) {
        return tokens == null ? List.of() : tokens.list(userId).stream().map(PersonalTokenView::of).toList();
    }

    /**
     * A new long-lived token for employee {@code userId}'s own computers; refused while the company doesn't allow
     * personal Workers. It works for more than one computer and until deleted.
     */
    public NewPersonalToken newPersonalToken(String userId, String name) {
        if (tokens == null || personal == null || !personal.allowed()) {
            throw new ForbiddenException("公司还没有允许员工接入自己的电脑（管理员在 系统设置 → 公司 里开启）");
        }
        String secret = secret(PERSONAL);
        Instant now = Instant.now();
        com.superagent.core.worker.PersonalWorkerToken t = new com.superagent.core.worker.PersonalWorkerToken(
                UUID.randomUUID().toString(), TenantContext.require(), userId, tokenName(name), hash(secret), now, null);
        tokens.add(t);
        return new NewPersonalToken(PersonalTokenView.of(t), secret);
    }

    /** Employee {@code userId} deletes one of their tokens: computers registered with it keep their credentials. */
    public void deletePersonalToken(String userId, String id) {
        if (tokens == null || !tokens.delete(id, userId)) {
            throw new NotFoundException("没有这个令牌：" + id);
        }
    }

    /** Employee {@code userId}'s own computers in this company. */
    public List<Worker> mine(String userId) {
        return store.ownedBy(TenantContext.require(), userId);
    }

    /** Employee {@code userId} removes one of their computers: its credential stops working, it's disconnected now. */
    public void removeMine(String userId, String id) {
        revokeNow(mine(userId, id).id());
    }

    private Worker mine(String userId, String id) {
        return store.find(id).filter(Worker::personal)
                .filter(x -> TenantContext.require().equals(x.companyId()) && userId.equals(x.ownerId()))
                .orElseThrow(() -> new NotFoundException("没有这台电脑：" + id));
    }

    /**
     * Its owner's choices for an employee's own computer (v0.4 §7): {@code idleOnly}, take work only while it's idle;
     * {@code maxRuns}, at most this many at once (null: as many as it says it can); {@code reviewModel}, the model a
     * review there runs on (null: one picked unlike the work's).
     */
    public record PersonalOptions(boolean idleOnly, Integer maxRuns, String reviewModel) {
        static final PersonalOptions NONE = new PersonalOptions(false, null, null);

        public PersonalOptions(boolean idleOnly, Integer maxRuns) {
            this(idleOnly, maxRuns, null);
        }
    }

    public PersonalOptions options(String workerId) {
        return options(store, workerId);
    }

    static PersonalOptions options(WorkerStore store, String workerId) {
        return store.options(workerId).map(j -> {
            try {
                return JSON.readValue(j, PersonalOptions.class);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                return PersonalOptions.NONE;
            }
        }).orElse(PersonalOptions.NONE);
    }

    /** {@code userId} sets their computer's options; its room for runs follows at once. */
    public PersonalOptions setMyOptions(String userId, String id, PersonalOptions options) {
        Worker w = mine(userId, id);
        if (options.maxRuns() != null && (options.maxRuns() < 1 || options.maxRuns() > 64)) {
            throw new IllegalArgumentException("同时最多跑几个要在 1 到 64 之间");
        }
        if (options.reviewModel() != null && !options.reviewModel().isBlank()
                && !WorkspacePlacement.modelsOn(w).contains(options.reviewModel().strip())) {
            throw new IllegalArgumentException("这台电脑上的账号没有这个模型：" + options.reviewModel());
        }
        if (options.reviewModel() != null && options.reviewModel().isBlank()) {
            options = new PersonalOptions(options.idleOnly(), options.maxRuns(), null);
        }
        try {
            store.setOptions(w.id(), JSON.writeValueAsString(options));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        int said = reportedCapacity(w);
        store.registered(w.id(), w.name(), w.isolation(), capped(w.id(), said), w.version(), w.info(),
                w.lastSeenAt() == null ? Instant.now() : w.lastSeenAt());
        return options;
    }

    /** The room it says it has, no more than its owner lets it take. */
    private int capped(String id, int said) {
        Integer max = options(id).maxRuns();
        return max == null ? said : Math.min(said, max);
    }

    private int reportedCapacity(Worker w) {
        try {
            com.fasterxml.jackson.databind.JsonNode info = JSON.readTree(w.info() == null ? "{}" : w.info());
            return info.path("capacity").canConvertToInt() && info.path("capacity").asInt() > 0 ? info.path("capacity").asInt()
                    : w.capacity();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return w.capacity();
        }
    }

    /** An employee left (v0.4 §7: disabled or deleted): their computers and tokens no longer connect. */
    public void revokeOwnedBy(String companyId, String userId) {
        store.ownedBy(companyId, userId).stream().filter(w -> w.state() != Worker.State.REVOKED).forEach(w -> revokeNow(w.id()));
        if (tokens != null) {
            TenantContext.run(companyId, () -> tokens.deleteAll(companyId, userId));
        }
    }

    /** A Worker just registered, and its credential: the only time it's seen; only its hash is kept. */
    public record Registered(Worker worker, String credential) {
    }

    /** Who a connecting secret is: a Worker not revoked, or a new one when it's the current registration token. */
    public Optional<Caller> authenticate(String secret) {
        if (secret == null) {
            return Optional.empty();
        }
        if (secret.startsWith(CLUSTER)) {
            return clusterCaller(secret);
        }
        if (secret.startsWith(CREDENTIAL)) {
            return store.byCredentialHash(hash(secret)).filter(w -> w.state() != Worker.State.REVOKED).map(Caller::new);
        }
        if (secret.startsWith(PERSONAL)) {
            if (tokens == null) {
                return Optional.empty();
            }
            return tokens.findByHash(hash(secret))
                    .filter(t -> personal != null && TenantContext.call(t.companyId(), personal::allowed))
                    .map(t -> new Caller(null, t, null));
        }
        if (secret.startsWith(REGISTRATION)) {
            byte[] given = hash(secret).getBytes(StandardCharsets.US_ASCII);
            return TenantContext.call(Company.DEFAULT_ID, () -> store.enabledRegistrationTokenByHash(hash(secret)))
                    .filter(t -> MessageDigest.isEqual(t.tokenHash().getBytes(StandardCharsets.US_ASCII), given))
                    .map(t -> new Caller(null, null, t.id()));
        }
        return Optional.empty();
    }

    /** A registration token as the operator sees it: never the token itself. */
    public record TokenView(String id, String name, boolean disabled, String createdBy, Instant createdAt,
                            Instant lastUsedAt) {

        static TokenView of(com.superagent.core.worker.RegistrationToken t) {
            return new TokenView(t.id(), t.name(), t.disabled(), t.createdBy(), t.createdAt(), t.lastUsedAt());
        }
    }

    /** A new registration token, and its plaintext: the only time it's seen (only its hash is kept). */
    public record NewToken(TokenView token, String secret) {
    }

    public List<TokenView> tokens() {
        requireOperator();
        return store.registrationTokens().stream().map(TokenView::of).toList();
    }

    /** Another token Workers may register with; the ones before keep working. */
    public NewToken newToken(String name, String createdBy) {
        requireOperator();
        String token = secret(REGISTRATION);
        com.superagent.core.worker.RegistrationToken t = new com.superagent.core.worker.RegistrationToken(
                UUID.randomUUID().toString(), tokenName(name), hash(token), false, createdBy, Instant.now(), null,
                Company.DEFAULT_ID);
        store.createRegistrationToken(t);
        record(createdBy, "token.issue", t.id(), t.name(), "worker registration token");
        return new NewToken(TokenView.of(t), token);
    }

    /** Its name and whether it's enabled (either null: left as it is); the token itself can't change. */
    public TokenView updateToken(String id, String name, Boolean disabled) {
        return updateToken(id, name, disabled, null);
    }

    /** {@code actor}: who changed it; disabling a token is recorded as a revocation. */
    public TokenView updateToken(String id, String name, Boolean disabled, String actor) {
        requireOperator();
        com.superagent.core.worker.RegistrationToken t = token(id);
        String named = name == null ? t.name() : tokenName(name);
        boolean off = disabled == null ? t.disabled() : disabled;
        store.updateRegistrationToken(t.id(), named, off);
        boolean revoked = !t.disabled() && off;
        record(actor, revoked ? "token.revoke" : "token.update", t.id(), named,
                revoked ? "disabled" : "name=" + named + "; disabled=" + off);
        return TokenView.of(t.renamed(named).withDisabled(off));
    }

    /** Gone: Workers already registered with it keep their credentials. */
    public void deleteToken(String id) {
        deleteToken(id, null);
    }

    /** {@code actor}: who removed it. */
    public void deleteToken(String id, String actor) {
        requireOperator();
        com.superagent.core.worker.RegistrationToken t = token(id);
        store.deleteRegistrationToken(id);
        record(actor, "token.revoke", id, t.name(), "deleted");
    }

    private void record(String actor, String action, String targetId, String targetName, String detail) {
        if (audit == null || actor == null) {
            return;
        }
        audit.record(actor, action, "worker_token", targetId, targetName, detail);
    }

    private com.superagent.core.worker.RegistrationToken token(String id) {
        return store.registrationToken(id)
                .orElseThrow(() -> new NotFoundException("没有这个注册令牌：" + id));
    }

    private static String tokenName(String name) {
        String n = name == null ? "" : name.strip();
        return n.isEmpty() ? "Token" : n.length() > 128 ? n.substring(0, 128) : n;
    }

    /** The record of the Worker the control plane starts itself (single-machine installs): always the same one. */
    public static final String EMBEDDED = "embedded";

    /**
     * This node's embedded Worker: {@link #EMBEDDED} on a single node; {@code embedded-<node>} in a cluster
     * (superagent.node.id set), so two router+worker nodes don't replace each other's credential.
     */
    private static volatile String embeddedId = EMBEDDED;

    public static String embeddedId() {
        return embeddedId;
    }

    /** Set once at start from superagent.node.id; blank keeps {@link #EMBEDDED}. */
    static void useNodeId(String nodeId) {
        embeddedId = embeddedIdFor(nodeId);
    }

    static String embeddedIdFor(String nodeId) {
        return nodeId == null || nodeId.isBlank() ? EMBEDDED : EMBEDDED + "-" + nodeId.strip();
    }

    /** Its display name: with the node id in a cluster, so nodes don't all show as "内置 Worker". */
    public static String embeddedName() {
        return embeddedName(embeddedId);
    }

    static String embeddedName(String id) {
        return id == null || EMBEDDED.equals(id) || !id.startsWith(EMBEDDED + "-")
                ? "内置 Worker" : "内置 Worker（" + id.substring(EMBEDDED.length() + 1) + "）";
    }

    /** A cluster Worker (a worker-only node trusted by the cluster secret) is {@code node-<node id>}. */
    static final String CLUSTER = "cluster:";
    private static final java.util.regex.Pattern NODE_ID = java.util.regex.Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private volatile String clusterSecret = "";

    @org.springframework.beans.factory.annotation.Autowired
    void setCluster(@org.springframework.beans.factory.annotation.Value("${superagent.cluster.secret:}") String secret,
                    @org.springframework.beans.factory.annotation.Value("${superagent.node.id:}") String nodeId) {
        this.clusterSecret = secret == null ? "" : secret.strip();
        useNodeId(nodeId);
    }

    /** Tests: the deployment's cluster secret. */
    void clusterSecret(String secret) {
        this.clusterSecret = secret == null ? "" : secret.strip();
    }

    /**
     * {@code cluster:<node>:<secret>}: a Worker of this deployment, trusted by the cluster secret (no registration
     * token). Its record is {@code node-<node>}, made the first time; a revoked one stays out.
     */
    private Optional<Caller> clusterCaller(String given) {
        String rest = given.substring(CLUSTER.length());
        int colon = rest.indexOf(':');
        if (clusterSecret.isEmpty() || colon <= 0) {
            return Optional.empty();
        }
        String node = rest.substring(0, colon);
        byte[] secret = rest.substring(colon + 1).getBytes(StandardCharsets.UTF_8);
        if (!NODE_ID.matcher(node).matches()
                || !MessageDigest.isEqual(secret, clusterSecret.getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        String id = "node-" + node;
        Optional<Worker> known = store.find(id);
        if (known.isEmpty()) {
            Instant now = Instant.now();
            store.create(new Worker(id, Worker.Kind.SHARED, node, "none", 1, Worker.State.LOST, null, "{}", now, now),
                    hash(secret(CREDENTIAL))); // never handed out: it connects with the cluster secret
            known = store.find(id);
        }
        return known.filter(w -> w.state() != Worker.State.REVOKED).map(Caller::new);
    }

    /**
     * A new credential for the embedded Worker, made on every start of it (no registration token: v0.4 §2); its record
     * is made the first time. Empty when the operator revoked it.
     */
    public Optional<String> embeddedCredential() {
        String embedded = embeddedId();
        Optional<Worker> known = store.find(embedded);
        if (known.filter(w -> w.state() == Worker.State.REVOKED).isPresent()) {
            return Optional.empty();
        }
        String credential = secret(CREDENTIAL);
        if (known.isPresent()) {
            // Rotating while it is still connected means another SuperAgent is on this install: the older one's Worker
            // loses its credential and every repository of its turns stops being writable, silently.
            if (known.get().state() == Worker.State.ONLINE) {
                log.warn("embedded Worker is still online and its credential is being replaced: another SuperAgent "
                        + "instance is probably running on this machine; stop it before starting a new one");
            }
            store.setCredential(embedded, hash(credential));
        } else {
            Instant now = Instant.now();
            store.create(new Worker(embedded, Worker.Kind.SHARED, embeddedName(), "none", 1, Worker.State.LOST, null, "{}",
                    now, now), hash(credential));
        }
        return Optional.of(credential);
    }

    /** A Worker connecting for the first time: its record, and the credential it connects with from now on. */
    Registered register(String name, Map<String, Object> info, String version) {
        return register(name, info, version, new Caller(null));
    }

    /** {@link #register(String, Map, String)} as {@code caller}: with a personal token, the employee's personal Worker. */
    Registered register(String name, Map<String, Object> info, String version, Caller caller) {
        String credential = secret(CREDENTIAL);
        Instant now = Instant.now();
        var t = caller.personal();
        Worker w = new Worker(UUID.randomUUID().toString(), t == null ? Worker.Kind.SHARED : Worker.Kind.PERSONAL, name(name),
                isolation(info), capacity(info), Worker.State.ONLINE, version, json(info), now, now,
                t == null ? null : t.companyId(), t == null ? null : t.userId());
        store.create(w, hash(credential));
        if (caller.registrationToken() != null) {
            // The token is needed once per machine; the page shows when each was last used.
            TenantContext.run(Company.DEFAULT_ID, () -> store.registrationTokenUsed(caller.registrationToken(), now));
        }
        if (t != null) {
            // The same token connects more than one computer; the page shows when it was last used.
            TenantContext.run(t.companyId(), () -> tokens.used(t.id(), now));
        }
        return new Registered(w, credential);
    }

    /** A known Worker registered again: what it says now; online again unless it's draining. */
    Worker registered(Worker w, String name, Map<String, Object> info, String version) {
        store.registered(w.id(), name(name), isolation(info), capped(w.id(), capacity(info)), version, json(info), Instant.now());
        if (w.state() == Worker.State.LOST) {
            store.setState(w.id(), Worker.State.ONLINE);
        }
        return store.find(w.id()).orElseThrow(() -> new NotFoundException("no such Worker: " + w.id()));
    }

    void seen(String id) {
        store.seen(id, Instant.now());
        // Connected to several routers: one losing it marked it lost; a heartbeat on another says it's still here.
        if (registry.link(id).isPresent()) {
            store.find(id).filter(w -> w.state() == Worker.State.LOST).ifPresent(w -> store.setState(id, Worker.State.ONLINE));
        }
    }

    /** Not connected any more (unless it was draining or revoked, which it stays). */
    void lost(String id) {
        store.find(id).filter(w -> w.state() == Worker.State.ONLINE).ifPresent(w -> store.setState(id, Worker.State.LOST));
    }

    public List<Worker> list() {
        requireOperator();
        return store.list();
    }

    /**
     * What the caller may see: the platform operator everything; a company's admins the shared machines plus their
     * own people's computers (never another company's).
     */
    public List<Worker> listFor(boolean operator) {
        if (operator) {
            return store.list();
        }
        String company = TenantContext.require();
        return store.list().stream()
                .filter(w -> !w.personal() || company.equals(w.companyId()))
                .toList();
    }

    /** Disabled: takes no new work; what it runs goes on (equivalent to the old drain). */
    public void disable(String id) {
        requireOperator();
        require(id);
        store.setState(id, Worker.State.DRAINING);
    }

    /**
     * The operator's desired isolation level for this Worker's runs; null or blank: follow the platform default. It
     * only changes what later runs are expected to use; the Worker itself isn't restarted or asked.
     */
    public Worker setDesiredIsolation(String id, String level, String actor) {
        requireOperator();
        require(id);
        String valid = com.superagent.core.worker.IsolationLevel.check(level, true);
        store.setDesiredIsolation(id, valid);
        record(actor, "worker.isolation", id, store.find(id).map(Worker::name).orElse(id),
                valid == null ? "follow default" : "desired=" + valid);
        return store.find(id).orElseThrow(() -> new NotFoundException("no such Worker: " + id));
    }

    /** A disabled Worker takes work again: online if it's connected, else lost until it is. */
    public void enable(String id) {
        requireOperator();
        require(id);
        if (store.find(id).orElseThrow().state() == Worker.State.DRAINING) {
            store.setState(id, registry.online().contains(id) ? Worker.State.ONLINE : Worker.State.LOST);
        }
    }

    /**
     * Gone from the list. Refused while it still runs anything: a run would be left without a machine to report to.
     * Workers registered with it are not affected (they have credentials of their own).
     */
    public void delete(String id) {
        requireOperator();
        require(id);
        int running = registry.runs(id);
        if (running > 0) {
            throw new com.superagent.core.error.ConflictException(
                    "这台 Worker 上还有 " + running + " 个任务在跑：先禁用它，等任务跑完再删除");
        }
        store.delete(id);
        registry.disconnect(id);
    }

    private void revokeNow(String id) {
        store.setState(id, Worker.State.REVOKED);
        registry.disconnect(id);
    }

    private void require(String id) {
        requireOperator();
        if (store.find(id).isEmpty()) {
            throw new NotFoundException("no such Worker: " + id);
        }
    }

    private static void requireOperator() {
        if (!Company.DEFAULT_ID.equals(TenantContext.require())) {
            throw new ForbiddenException("执行机器是平台的资源，由平台运营方管理");
        }
    }

    private static String name(String name) {
        String n = name == null ? "" : name.strip();
        return n.isEmpty() ? "worker" : n.length() > 128 ? n.substring(0, 128) : n;
    }

    /** How its runs are kept apart, as it reported (before 1.7: bubblewrap when its sandbox was on), else none. */
    private static String isolation(Map<String, Object> info) {
        if (info.get("isolation") instanceof String s && !s.isBlank()) {
            return s.length() > 32 ? s.substring(0, 32) : s;
        }
        return Boolean.TRUE.equals(info.get("sandbox")) ? "bwrap" : "none";
    }

    /** How many runs it takes at once, as it reported; 0 when it didn't say. */
    private static int capacity(Map<String, Object> info) {
        return info.get("capacity") instanceof Number n ? Math.max(0, n.intValue()) : 0;
    }

    private static String json(Map<String, Object> info) {
        try {
            return JSON.writeValueAsString(new LinkedHashMap<>(info));
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String secret(String prefix) {
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
