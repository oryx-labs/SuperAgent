package com.superagent.permission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.net.EgressDeniedException;
import com.superagent.core.net.EgressGuard;
import com.superagent.core.permission.PermissionGroup;
import com.superagent.core.permission.PermissionGroupSource;
import com.superagent.core.permission.PermissionGroupSourceStore;
import com.superagent.core.permission.PermissionGroupStore;
import com.superagent.core.security.SecretCipher;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * External groups and business roles kept in step with a company's directory (docs/superagent-permission.html §4.2):
 * a SCIM 2.0 Groups endpoint or an LDAP directory. Each sync replaces what that source says about its groups —
 * groups that disappeared are removed, members are replaced — and the groups live in the permission groups with
 * source {@code scim:<id>} or {@code ldap:<id>}, so the built-in rules (and an external PDP, through the subject's
 * groups) can use them like the groups an identity provider reports at sign-in.
 */
@Service
public class ExternalGroupSync {

    private static final Logger log = LoggerFactory.getLogger(ExternalGroupSync.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_GROUPS = 500;
    private static final int MAX_MEMBERS = 2000;
    private static final int MAX_NAME = 255;
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final Pattern SOURCE_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Set<String> KINDS = Set.of(PermissionGroupSource.SCIM, PermissionGroupSource.LDAP);

    private final PermissionGroupSourceStore sources;
    private final PermissionGroupStore groups;
    private final PermissionService permissions;
    private final UserStore users;
    private AuditRecorder audit; // null in tests
    private SecretCipher cipher; // null in tests that store no credential

    public ExternalGroupSync(PermissionGroupSourceStore sources, PermissionGroupStore groups,
                             PermissionService permissions, UserStore users) {
        this.sources = sources;
        this.groups = groups;
        this.permissions = permissions;
        this.users = users;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    @Autowired(required = false)
    void setCipher(SecretCipher cipher) {
        this.cipher = cipher;
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    // --- administration ---

    public record SourceInput(String kind, Boolean enabled, String endpoint, String configJson, String secret,
                              Integer syncMinutes) {
    }

    public List<PermissionGroupSource> list() {
        return sources.list();
    }

    /** One synced group as the admin page shows it: its source and how many people it has. */
    public record GroupView(PermissionGroup group, int members) {
    }

    public List<GroupView> groups() {
        return groups.groups().stream().map(g -> new GroupView(g, groups.members(g.id()).size())).toList();
    }

    /**
     * Saves a directory source. A blank secret keeps the stored one while the kind and address stay the same (a new
     * address needs it typed again, so a credential never follows a changed endpoint).
     */
    public PermissionGroupSource save(String id, SourceInput in, String actor) {
        if (id == null || !SOURCE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("来源标识只能用小写字母、数字、_ 和 -（最多 32 个字符）");
        }
        String kind = in == null || in.kind() == null ? "" : in.kind().strip().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new IllegalArgumentException("同步类型只能是 SCIM 或 LDAP");
        }
        String endpoint = in.endpoint() == null ? "" : in.endpoint().strip();
        if (endpoint.isEmpty()) {
            throw new IllegalArgumentException("请填写目录地址");
        }
        String config = validatedConfig(kind, in.configJson(), endpoint);
        PermissionGroupSource current = sources.find(id).orElse(null);
        String secretCipher = null;
        if (in.secret() != null && !in.secret().isBlank()) {
            if (cipher == null) {
                throw new IllegalStateException("没有可用的加密组件，无法保存凭据");
            }
            secretCipher = cipher.encrypt(in.secret().strip());
        } else if (current != null && kind.equals(current.kind()) && endpoint.equals(current.endpoint())) {
            secretCipher = current.secretCipher();
        }
        int syncMinutes = in.syncMinutes() == null
                ? (current == null ? PermissionGroupSource.DEFAULT_SYNC_MINUTES : current.syncMinutes())
                : in.syncMinutes();
        if (syncMinutes < 0 || syncMinutes > 1440) {
            throw new IllegalArgumentException("同步间隔需在 0 到 1440 分钟之间（0 表示只手动同步）");
        }
        boolean enabled = in.enabled() != null ? in.enabled() : (current == null || current.enabled());
        Instant now = Instant.now();
        PermissionGroupSource saved = sources.save(new PermissionGroupSource(id, TenantContext.require(), kind,
                enabled, endpoint, config, secretCipher, syncMinutes,
                current == null ? null : current.lastSyncAt(), current == null ? null : current.lastStatus(),
                current == null ? null : current.lastError(), actor, now));
        record(actor, "permission.group_source.save", id, "kind=" + kind + " endpoint=" + endpoint
                + (enabled ? "" : " disabled") + " every=" + syncMinutes + "m");
        return saved;
    }

    /** Removes the directory source and the groups last synced from it. */
    public void delete(String id, String actor) {
        PermissionGroupSource src = sources.find(id).orElseThrow(() -> new NotFoundException("同步来源不存在：" + id));
        sources.delete(id);
        String key = sourceKey(src);
        for (PermissionGroup g : groups.groups()) {
            if (key.equals(g.source())) {
                groups.deleteGroup(g.id());
            }
        }
        permissions.invalidate(TenantContext.require());
        record(actor, "permission.group_source.delete", id, "kind=" + src.kind());
    }

    private String validatedConfig(String kind, String raw, String endpoint) {
        String config = raw == null || raw.isBlank() ? null : raw.strip();
        JsonNode node = null;
        if (config != null) {
            try {
                node = JSON.readTree(config);
            } catch (Exception e) {
                throw new IllegalArgumentException("配置不是合法的 JSON：" + e.getMessage());
            }
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("配置必须是 JSON 对象");
            }
        }
        if (PermissionGroupSource.SCIM.equals(kind)) {
            try {
                URI uri = (scimAllowPrivate(node) ? EgressGuard.ANY : EgressGuard.PUBLIC_ONLY).check(endpoint);
                if (!scimAllowPrivate(node) && !"https".equalsIgnoreCase(uri.getScheme())) {
                    throw new IllegalArgumentException("SCIM 地址必须使用 https（或在配置里设置 allowPrivate）");
                }
            } catch (EgressDeniedException e) {
                throw new IllegalArgumentException("地址不可用：" + e.getMessage());
            }
        } else {
            ldapTarget(endpoint, scimAllowPrivate(node));
            if (node == null || node.path("baseDn").asText("").isBlank()) {
                throw new IllegalArgumentException("LDAP 配置里需要 baseDn（搜索组的起始节点）");
            }
        }
        return config;
    }

    /**
     * The LDAP address checked like any other outbound endpoint: only ldap / ldaps with a host, ldaps and a public
     * address unless the administrator allowed internal ones in the settings — and even then link-local / metadata
     * addresses stay refused. Checked when saving and again on every sync.
     */
    static URI ldapTarget(String endpoint, boolean allowPrivate) {
        URI uri;
        try {
            uri = new URI(endpoint == null ? "" : endpoint.strip());
        } catch (Exception e) {
            throw new IllegalArgumentException("LDAP 地址不合法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("ldap") && !scheme.equals("ldaps")) {
            throw new IllegalArgumentException("LDAP 地址需以 ldap:// 或 ldaps:// 开头");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("LDAP 地址里没有主机名");
        }
        if (!allowPrivate && !scheme.equals("ldaps")) {
            throw new IllegalArgumentException("LDAP 地址必须使用 ldaps://（或在配置里设置 allowPrivate）");
        }
        String h = host.toLowerCase(Locale.ROOT).replace("[", "").replace("]", "");
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(h);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("找不到这个主机：" + host);
        }
        for (InetAddress a : addresses) {
            if (a.isLinkLocalAddress() || a.isAnyLocalAddress() || a.isMulticastAddress()) {
                throw new IllegalArgumentException("不允许连接这个地址");
            }
            if (!allowPrivate && (!EgressGuard.isPublic(a) || h.equals("localhost") || h.endsWith(".localhost")
                    || h.endsWith(".local") || h.endsWith(".internal"))) {
                throw new IllegalArgumentException("不允许连接内网地址（可在配置里设置 allowPrivate）");
            }
        }
        return uri;
    }

    private static boolean scimAllowPrivate(JsonNode config) {
        return config != null && config.path("allowPrivate").asBoolean(false);
    }

    // --- syncing ---

    public record SyncResult(int groups, int members, String status, String error) {
    }

    /** Syncs one source now (the administrator's button). A failure is recorded on the source and thrown. */
    public SyncResult sync(String id) {
        PermissionGroupSource src = sources.find(id).orElseThrow(() -> new NotFoundException("同步来源不存在：" + id));
        return sync(src);
    }

    /** What the scheduled run does for the current company: every enabled source whose interval has come. */
    public void syncDue() {
        Instant now = Instant.now();
        for (PermissionGroupSource src : sources.list()) {
            if (!src.enabled() || src.syncMinutes() <= 0) {
                continue;
            }
            if (src.lastSyncAt() != null && src.lastSyncAt().plusSeconds(60L * src.syncMinutes()).isAfter(now)) {
                continue;
            }
            try {
                sync(src);
            } catch (RuntimeException e) {
                log.warn("directory sync {} failed: {}", src.id(), e.getMessage());
            }
        }
    }

    private SyncResult sync(PermissionGroupSource src) {
        String company = TenantContext.require();
        try {
            List<DirGroup> found = switch (src.kind()) {
                case PermissionGroupSource.SCIM -> fetchScim(src);
                case PermissionGroupSource.LDAP -> fetchLdap(src);
                default -> throw new IllegalStateException("未知同步类型：" + src.kind());
            };
            int members = apply(company, src, found);
            sources.markSync(src.id(), Instant.now(), PermissionGroupSource.OK, null);
            record(src.updatedBy(), "permission.group_source.sync", src.id(),
                    "groups=" + found.size() + " members=" + members);
            return new SyncResult(found.size(), members, PermissionGroupSource.OK, null);
        } catch (RuntimeException e) {
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            sources.markSync(src.id(), Instant.now(), PermissionGroupSource.ERROR,
                    error.length() > 500 ? error.substring(0, 500) : error);
            throw e;
        }
    }

    private record DirGroup(String externalId, String name, List<String> members) {
    }

    /** Replaces what this source says: its groups, their members, and drops the ones that disappeared. */
    private int apply(String company, PermissionGroupSource src, List<DirGroup> found) {
        String key = sourceKey(src);
        Instant now = Instant.now();
        Set<String> seen = new HashSet<>();
        int memberCount = 0;
        int count = 0;
        for (DirGroup g : found) {
            if (g.externalId() == null || g.externalId().isBlank() || count >= MAX_GROUPS) {
                continue;
            }
            String id = SsoGroupSync.groupId(key, g.externalId());
            String name = g.name() == null || g.name().isBlank() ? g.externalId() : g.name().strip();
            if (name.length() > MAX_NAME) {
                name = name.substring(0, MAX_NAME);
            }
            groups.saveGroup(new PermissionGroup(id, company, key, g.externalId(), name, now));
            Set<String> members = new LinkedHashSet<>(g.members());
            groups.replaceMembers(id, members, now);
            seen.add(id);
            memberCount += members.size();
            count++;
        }
        for (PermissionGroup old : groups.groups()) {
            if (key.equals(old.source()) && !seen.contains(old.id())) {
                groups.deleteGroup(old.id());
            }
        }
        permissions.invalidate(company);
        return memberCount;
    }

    private static String sourceKey(PermissionGroupSource src) {
        return src.kind().toLowerCase(Locale.ROOT) + ":" + src.id();
    }

    // --- SCIM 2.0 ---

    private List<DirGroup> fetchScim(PermissionGroupSource src) {
        JsonNode config = parseConfig(src.configJson());
        URI base = scimTarget(src.endpoint(), scimAllowPrivate(config));
        String token = decrypt(src.secretCipher());
        Map<String, String> index = userIndex();
        List<DirGroup> out = new ArrayList<>();
        int startIndex = 1;
        int count = 100;
        for (int page = 0; page < 50 && out.size() < MAX_GROUPS; page++) {
            String url = base.toString();
            if (url.endsWith("/")) {
                url = url.substring(0, url.length() - 1);
            }
            url += "/Groups?startIndex=" + startIndex + "&count=" + count;
            JsonNode root = scimGet(url, token, config);
            JsonNode resources = root.path("Resources");
            if (!resources.isArray() || resources.isEmpty()) {
                break;
            }
            for (JsonNode r : resources) {
                String externalId = r.path("externalId").asText("");
                if (externalId.isBlank()) {
                    externalId = r.path("id").asText("");
                }
                String name = r.path("displayName").asText("");
                Set<String> members = new LinkedHashSet<>();
                JsonNode list = r.path("members");
                if (list.isArray()) {
                    for (JsonNode m : list) {
                        String raw = m.path("value").asText("");
                        String user = resolveUser(index, raw);
                        if (user != null && members.size() < MAX_MEMBERS) {
                            members.add(user);
                        }
                    }
                }
                out.add(new DirGroup(externalId, name, List.copyOf(members)));
            }
            long total = root.path("totalResults").asLong(-1);
            startIndex += count;
            if (resources.size() < count || (total >= 0 && startIndex > total)) {
                break;
            }
        }
        return out;
    }

    private JsonNode scimGet(String url, String token, JsonNode config) {
        URI uri;
        try {
            uri = (scimAllowPrivate(config) ? EgressGuard.ANY : EgressGuard.PUBLIC_ONLY).check(url);
        } catch (EgressDeniedException e) {
            throw new IllegalStateException("地址不可用：" + e.getMessage());
        }
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Accept", "application/scim+json").header("Accept", "application/json").GET();
        if (token != null && !token.isBlank()) {
            b.header("Authorization", "Bearer " + token);
        }
        HttpResponse<InputStream> response;
        try {
            response = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new IllegalStateException("SCIM 请求超时");
        } catch (IOException e) {
            throw new IllegalStateException("SCIM 连接失败");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("SCIM 请求被中断");
        }
        String text;
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_BODY + 1);
            if (bytes.length > MAX_BODY) {
                throw new IllegalStateException("SCIM 响应过大");
            }
            text = new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 SCIM 响应失败");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("SCIM 返回 HTTP " + response.statusCode());
        }
        try {
            JsonNode root = JSON.readTree(text);
            if (root == null || !root.isObject()) {
                throw new IllegalStateException("SCIM 响应格式不对");
            }
            return root;
        } catch (IOException e) {
            throw new IllegalStateException("SCIM 响应不是 JSON");
        }
    }

    private static URI scimTarget(String endpoint, boolean allowPrivate) {
        try {
            URI uri = (allowPrivate ? EgressGuard.ANY : EgressGuard.PUBLIC_ONLY).check(endpoint);
            if (!allowPrivate && !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new IllegalArgumentException("SCIM 地址必须使用 https（或在配置里设置 allowPrivate）");
            }
            return uri;
        } catch (EgressDeniedException e) {
            throw new IllegalArgumentException("地址不可用：" + e.getMessage());
        }
    }

    // --- LDAP ---

    private List<DirGroup> fetchLdap(PermissionGroupSource src) {
        JsonNode config = parseConfig(src.configJson());
        if (config == null || config.path("baseDn").asText("").isBlank()) {
            throw new IllegalStateException("LDAP 配置里需要 baseDn");
        }
        URI target;
        try {
            target = ldapTarget(src.endpoint(), scimAllowPrivate(config));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(e.getMessage());
        }
        String baseDn = config.path("baseDn").asText().strip();
        String filter = config.path("groupFilter").asText("(objectClass=groupOfNames)");
        String nameAttr = config.path("groupNameAttr").asText("cn");
        String memberAttr = config.path("memberAttr").asText("member");
        List<String> userAttrs = new ArrayList<>();
        JsonNode ua = config.path("userAttrs");
        if (ua.isArray()) {
            for (JsonNode n : ua) {
                if (!n.asText("").isBlank()) {
                    userAttrs.add(n.asText().strip());
                }
            }
        }
        if (userAttrs.isEmpty()) {
            userAttrs = List.of("uid", "sAMAccountName", "mail", "cn");
        }
        String bindDn = config.path("bindDn").asText("");
        String password = decrypt(src.secretCipher());
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, target.toString());
        env.put("com.sun.jndi.ldap.connect.timeout", "5000");
        env.put("com.sun.jndi.ldap.read.timeout", "10000");
        if (!bindDn.isBlank()) {
            env.put(Context.SECURITY_AUTHENTICATION, "simple");
            env.put(Context.SECURITY_PRINCIPAL, bindDn);
            if (password != null) {
                env.put(Context.SECURITY_CREDENTIALS, password);
            }
        }
        Map<String, String> index = userIndex();
        List<DirGroup> out = new ArrayList<>();
        DirContext ctx = null;
        NamingEnumeration<SearchResult> results = null;
        try {
            ctx = new InitialDirContext(env);
            SearchControls sc = new SearchControls();
            sc.setSearchScope(SearchControls.SUBTREE_SCOPE);
            sc.setCountLimit(MAX_GROUPS);
            sc.setTimeLimit(15_000);
            sc.setReturningAttributes(new String[]{nameAttr, memberAttr});
            results = ctx.search(baseDn, filter, sc);
            while (results.hasMore() && out.size() < MAX_GROUPS) {
                SearchResult sr = results.next();
                Attributes attrs = sr.getAttributes();
                String name = firstValue(attrs, nameAttr);
                String externalId = name == null || name.isBlank() ? sr.getNameInNamespace() : name;
                if (name == null || name.isBlank()) {
                    name = externalId;
                }
                Set<String> members = new LinkedHashSet<>();
                Attribute memberValues = attribute(attrs, memberAttr);
                if (memberValues != null) {
                    for (NamingEnumeration<?> e = memberValues.getAll(); e.hasMore() && members.size() < MAX_MEMBERS; ) {
                        Object raw = e.next();
                        if (raw == null) {
                            continue;
                        }
                        String user = resolveUser(index, ldapMemberKey(String.valueOf(raw), userAttrs));
                        if (user != null) {
                            members.add(user);
                        }
                    }
                }
                out.add(new DirGroup(externalId, name, List.copyOf(members)));
            }
        } catch (javax.naming.NamingException e) {
            throw new IllegalStateException("LDAP 查询失败：" + e.getMessage());
        } finally {
            try {
                if (results != null) {
                    results.close();
                }
                if (ctx != null) {
                    ctx.close();
                }
            } catch (javax.naming.NamingException ignored) {
                // closing is best effort
            }
        }
        return out;
    }

    private static Attribute attribute(Attributes attrs, String name) {
        Attribute a = attrs.get(name);
        if (a != null) {
            return a;
        }
        try {
            for (NamingEnumeration<? extends Attribute> e = attrs.getAll(); e.hasMore(); ) {
                Attribute candidate = e.next();
                if (candidate.getID() != null && candidate.getID().equalsIgnoreCase(name)) {
                    return candidate;
                }
            }
        } catch (javax.naming.NamingException ignored) {
            // treated as absent
        }
        return null;
    }

    private static String firstValue(Attributes attrs, String name) {
        Attribute a = attribute(attrs, name);
        if (a == null) {
            return null;
        }
        try {
            Object v = a.get();
            return v == null ? null : String.valueOf(v);
        } catch (javax.naming.NamingException e) {
            return null;
        }
    }

    /** A member attribute value (a DN like uid=alice,ou=people,dc=acme or a bare uid) to the key to look up. */
    static String ldapMemberKey(String raw, List<String> userAttrs) {
        String value = raw == null ? "" : raw.strip();
        if (!value.contains("=")) {
            return value;
        }
        for (String attr : userAttrs) {
            Matcher m = Pattern.compile("(?i)(?:^|,)\\s*" + Pattern.quote(attr) + "=([^,]+)").matcher(value);
            if (m.find()) {
                return m.group(1).strip();
            }
        }
        return "";
    }

    // --- shared ---

    private static JsonNode parseConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(raw);
        } catch (IOException e) {
            return null;
        }
    }

    private String decrypt(String cipherText) {
        if (cipherText == null || cipherText.isBlank()) {
            return null;
        }
        if (cipher == null) {
            throw new IllegalStateException("没有可用的加密组件，无法读取凭据");
        }
        try {
            return cipher.decrypt(cipherText);
        } catch (IllegalStateException e) {
            throw new IllegalStateException("凭据无法解密，请重新填写");
        }
    }

    /** Every way a directory may name a person, to their platform user id in the current company. */
    private Map<String, String> userIndex() {
        Map<String, String> index = new HashMap<>();
        for (User u : users.listUsers()) {
            putIndex(index, u.id(), u.id());
            putIndex(index, u.username(), u.id());
            putIndex(index, u.email(), u.id());
            putIndex(index, u.externalId(), u.id());
            putIndex(index, u.phone(), u.id());
        }
        return index;
    }

    private static void putIndex(Map<String, String> index, String key, String userId) {
        if (key == null || key.isBlank()) {
            return;
        }
        String k = key.strip();
        index.putIfAbsent(k, userId);
        index.putIfAbsent(k.toLowerCase(Locale.ROOT), userId);
    }

    private static String resolveUser(Map<String, String> index, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String key = raw.strip();
        String id = index.get(key);
        return id != null ? id : index.get(key.toLowerCase(Locale.ROOT));
    }

    private void record(String actor, String action, String id, String detail) {
        if (audit != null) {
            audit.record(actor == null ? AuditRecorder.SYSTEM : actor, action, "permission_group_source", id,
                    null, detail);
        }
    }
}
