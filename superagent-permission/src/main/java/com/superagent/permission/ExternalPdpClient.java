package com.superagent.permission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.superagent.core.net.EgressDeniedException;
import com.superagent.core.net.EgressGuard;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.Obligation;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.Subject;
import com.superagent.core.security.SecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Asks a company's own permission system (its PDP) over HTTP (docs/superagent-permission.html §4.1). Fail-closed:
 * a timeout, a non-2xx answer, unreadable JSON or a decision other than allow / deny all deny. Only allows are cached,
 * for at most the company's cache limit; repeated failures open a short circuit breaker so a dead PDP is not hammered.
 * The PDP is reached through {@link EgressGuard}: https and public addresses unless the administrator allowed
 * internal ones, and redirects are never followed (a redirect could carry the credential elsewhere).
 */
@Component
public class ExternalPdpClient {

    private static final Logger log = LoggerFactory.getLogger(ExternalPdpClient.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_BODY = 64 * 1024;
    private static final Set<String> OBLIGATIONS = Set.of(Obligation.REQUIRE_CONFIRM, Obligation.MAX_RESULT_BYTES);
    /** Identifier keys the subject resolver fills from the user's own record; every other key is an SSO identity. */
    private static final Set<String> PROFILE_IDS = Set.of("phone", "email", "employeeId", "username");
    static final int BREAKER_FAILURES = 5;
    static final Duration BREAKER_OPEN = Duration.ofSeconds(30);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private SecretCipher cipher; // null in tests that send no credential

    private record Cached(Decision decision, Instant until) {
    }

    private static final class Health {
        int failures;
        Instant openUntil;
        String lastError;
        Instant lastErrorAt;
    }

    /** Allowed decisions by company, then by request key. */
    private final Map<String, Map<String, Cached>> cache = new ConcurrentHashMap<>();
    private final Map<String, Health> health = new ConcurrentHashMap<>();
    /** Until when this company's PDP is assumed not to take batch requests (it failed or answered badly once). */
    private static final Duration NO_BATCH = Duration.ofMinutes(5);
    private final Map<String, Instant> noBatch = new ConcurrentHashMap<>();

    /** OAuth2 client-credentials tokens, by company + token address + client id (a changed config never reuses one). */
    private record Token(String value, Instant until) {
    }

    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

    @Autowired(required = false)
    void setCipher(SecretCipher cipher) {
        this.cipher = cipher;
    }

    /** What the admin page shows about the company's PDP: whether the breaker is open and the last failure. */
    public record Status(boolean open, int consecutiveFailures, String lastError, Instant lastErrorAt) {
    }

    public Status status(String companyId) {
        Health h = health.get(companyId);
        if (h == null) {
            return new Status(false, 0, null, null);
        }
        synchronized (h) {
            boolean open = h.openUntil != null && h.openUntil.isAfter(Instant.now());
            return new Status(open, h.failures, h.lastError, h.lastErrorAt);
        }
    }

    /** Forgets cached allows (a rule, config or identity changed). */
    public void clear(String companyId) {
        if (companyId == null) {
            cache.clear();
            health.clear();
            noBatch.clear();
            tokens.clear();
        } else {
            cache.remove(companyId);
            health.remove(companyId);
            noBatch.remove(companyId);
            tokens.keySet().removeIf(k -> k.startsWith(companyId + "|"));
        }
    }

    /** One question of a batch: the request and the relation already resolved for it. */
    public record Ask(PermissionRequest request, String relation) {
    }

    /**
     * Decisions for several questions. Cached allows answer first; the rest go as one call with {@code requests[]}
     * (the same payload as a single call, each with its own requestId) and the answer's {@code decisions[]} in the
     * same order. A PDP that does not take batches (fails or answers badly once) is asked one by one for a while.
     */
    public List<Decision> decideBatch(String companyId, PermissionProviderConfig config, List<Ask> asks) {
        List<Decision> out = new java.util.ArrayList<>(java.util.Collections.nCopies(asks.size(), (Decision) null));
        Map<String, Cached> byKey = cache.computeIfAbsent(companyId, c -> new ConcurrentHashMap<>());
        List<Integer> misses = new ArrayList<>();
        for (int i = 0; i < asks.size(); i++) {
            Ask ask = asks.get(i);
            Cached hit = byKey.get(cacheKey(ask.request(), ask.relation()));
            if (hit != null && hit.until().isAfter(Instant.now())) {
                out.set(i, hit.decision().withCached(true));
            } else {
                misses.add(i);
            }
        }
        if (misses.isEmpty()) {
            return out;
        }
        Health h = health.computeIfAbsent(companyId, c -> new Health());
        synchronized (h) {
            if (h.openUntil != null && h.openUntil.isAfter(Instant.now())) {
                Decision open = Decision.deny(Decision.SOURCE_EXTERNAL, "公司权限系统暂时不可用（已熔断）", null);
                for (int i : misses) {
                    out.set(i, open);
                }
                return out;
            }
        }
        if (misses.size() > 1 && batchAllowed(companyId)
                && PermissionProviderConfig.PRESET_STANDARD.equals(config.presetOrDefault())) {
            try {
                List<Decision> results = callBatch(config, asks, misses);
                synchronized (h) {
                    h.failures = 0;
                    h.openUntil = null;
                }
                for (int k = 0; k < misses.size(); k++) {
                    int idx = misses.get(k);
                    Decision d = results.get(k);
                    remember(byKey, asks.get(idx), d);
                    out.set(idx, d);
                }
                return out;
            } catch (PdpFailure e) {
                noBatch.put(companyId, Instant.now().plus(NO_BATCH));
                log.debug("company {} PDP batch call failed, asking one by one: {}", companyId, e.getMessage());
            }
        }
        for (int idx : misses) {
            Ask ask = asks.get(idx);
            out.set(idx, decide(companyId, config, ask.request(), ask.relation()));
        }
        return out;
    }

    private boolean batchAllowed(String companyId) {
        Instant until = noBatch.get(companyId);
        return until == null || !until.isAfter(Instant.now());
    }

    private static void remember(Map<String, Cached> byKey, Ask ask, Decision d) {
        if (d.allowed() && !d.ttl().isZero()) {
            byKey.put(cacheKey(ask.request(), ask.relation()), new Cached(d, Instant.now().plus(d.ttl())));
        }
    }

    /** The PDP's decision, from cache when an allow for the same question is still fresh. */
    public Decision decide(String companyId, PermissionProviderConfig config, PermissionRequest request,
                           String relation) {
        String key = cacheKey(request, relation);
        Map<String, Cached> byKey = cache.computeIfAbsent(companyId, c -> new ConcurrentHashMap<>());
        Cached hit = byKey.get(key);
        if (hit != null && hit.until().isAfter(Instant.now())) {
            return hit.decision().withCached(true);
        }
        Health h = health.computeIfAbsent(companyId, c -> new Health());
        synchronized (h) {
            if (h.openUntil != null && h.openUntil.isAfter(Instant.now())) {
                return Decision.deny(Decision.SOURCE_EXTERNAL, "公司权限系统暂时不可用（已熔断）", null);
            }
        }
        Decision decision;
        try {
            decision = call(config, request, relation);
        } catch (PdpFailure e) {
            fail(h, e.getMessage());
            return Decision.deny(Decision.SOURCE_EXTERNAL, "公司权限系统不可用：" + e.getMessage(), null);
        }
        synchronized (h) {
            h.failures = 0;
            h.openUntil = null;
        }
        if (decision.allowed() && !decision.ttl().isZero()) {
            byKey.put(key, new Cached(decision, Instant.now().plus(decision.ttl())));
        }
        return decision;
    }

    /** One call without cache or breaker: the admin's connection test. */
    public Decision probe(PermissionProviderConfig config, PermissionRequest request) {
        try {
            return call(config, request, null);
        } catch (PdpFailure e) {
            return Decision.deny(Decision.SOURCE_EXTERNAL, "公司权限系统不可用：" + e.getMessage(), null);
        }
    }

    private void fail(Health h, String error) {
        synchronized (h) {
            h.failures++;
            h.lastError = error;
            h.lastErrorAt = Instant.now();
            if (h.failures >= BREAKER_FAILURES) {
                h.openUntil = Instant.now().plus(BREAKER_OPEN);
                log.warn("permission PDP failed {} times in a row, pausing calls for {}s: {}", h.failures,
                        BREAKER_OPEN.toSeconds(), error);
            }
        }
    }

    static final class PdpFailure extends Exception {
        PdpFailure(String message) {
            super(message);
        }
    }

    private Decision call(PermissionProviderConfig config, PermissionRequest request, String relation)
            throws PdpFailure {
        String body;
        try {
            body = JSON.writeValueAsString(body(config, request, relation));
        } catch (IOException e) {
            throw new PdpFailure("无法生成判定请求");
        }
        return parse(post(config, body), config);
    }

    /** One batch call: {@code {"companyId":…,"requests":[…]}}; the answers come back in the same order. */
    private List<Decision> callBatch(PermissionProviderConfig config, List<Ask> asks, List<Integer> misses)
            throws PdpFailure {
        ObjectNode root = JSON.createObjectNode();
        root.put("companyId", config.companyId());
        ArrayNode requests = root.putArray("requests");
        for (int idx : misses) {
            Ask ask = asks.get(idx);
            requests.add(payload(config, ask.request(), ask.relation()));
        }
        String body;
        try {
            body = JSON.writeValueAsString(root);
        } catch (IOException e) {
            throw new PdpFailure("无法生成判定请求");
        }
        return parseBatch(post(config, body), config, misses.size());
    }

    /** POSTs a JSON body and returns the answer's text; timeouts, redirects, size and status are all fail-closed. */
    private String post(PermissionProviderConfig config, String body) throws PdpFailure {
        URI uri = target(config);
        Duration timeout = Duration.ofMillis(Math.max(200, Math.min(config.timeoutMs(), 30_000)));
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        authorize(b, config);
        HttpResponse<InputStream> response;
        try {
            response = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new PdpFailure("超时");
        } catch (IOException e) {
            throw new PdpFailure("连接失败");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PdpFailure("被中断");
        }
        String text;
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_BODY + 1);
            if (bytes.length > MAX_BODY) {
                throw new PdpFailure("响应过大");
            }
            text = new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new PdpFailure("读取响应失败");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new PdpFailure("HTTP " + response.statusCode());
        }
        return text;
    }

    static List<Decision> parseBatch(String text, PermissionProviderConfig config, int expected) throws PdpFailure {
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (IOException e) {
            throw new PdpFailure("响应不是 JSON");
        }
        JsonNode decisions = root == null ? null : root.path("decisions");
        if (decisions == null || !decisions.isArray() || decisions.size() != expected) {
            throw new PdpFailure("批量响应条数不对");
        }
        List<Decision> out = new ArrayList<>(expected);
        for (JsonNode d : decisions) {
            out.add(parse(d.toString(), config));
        }
        return out;
    }

    /** The PDP address, checked every call: https unless internal addresses were allowed, never link-local / metadata. */
    static URI target(PermissionProviderConfig config) throws PdpFailure {
        return target(config.endpoint(), config.allowPrivate());
    }

    /** An address the PDP or its token endpoint is reached at: https and public unless the administrator allowed otherwise. */
    static URI target(String endpoint, boolean allowPrivate) throws PdpFailure {
        if (endpoint == null || endpoint.isBlank()) {
            throw new PdpFailure("没有配置地址");
        }
        try {
            URI uri = (allowPrivate ? EgressGuard.ANY : EgressGuard.PUBLIC_ONLY).check(endpoint);
            if (!allowPrivate && !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new PdpFailure("必须使用 https（或显式允许内网 / 明文地址）");
            }
            return uri;
        } catch (EgressDeniedException e) {
            throw new PdpFailure(e.getMessage());
        }
    }

    private void authorize(HttpRequest.Builder b, PermissionProviderConfig config) throws PdpFailure {
        String type = config.authType() == null ? "NONE" : config.authType().toUpperCase();
        if ("NONE".equals(type)) {
            return;
        }
        if (config.secretCipher() == null || cipher == null) {
            throw new PdpFailure("没有配置凭据");
        }
        String secret;
        try {
            secret = cipher.decrypt(config.secretCipher());
        } catch (IllegalStateException e) {
            throw new PdpFailure("凭据无法解密，请重新填写");
        }
        switch (type) {
            case "BEARER" -> b.header("Authorization", "Bearer " + secret);
            case "API_KEY" -> b.header("X-API-Key", secret);
            case "OAUTH2" -> b.header("Authorization", "Bearer " + accessToken(config));
            default -> throw new PdpFailure("不支持的认证方式：" + type);
        }
    }

    /**
     * An OAuth2 client-credentials access token, asked for at the token address with the client id and secret
     * (form-encoded), cached until shortly before it expires. The token address gets the same egress checks as the
     * PDP's own address, redirects are never followed, and any failure denies the call (fail-closed).
     */
    private String accessToken(PermissionProviderConfig config) throws PdpFailure {
        if (config.tokenUrl() == null || config.tokenUrl().isBlank()) {
            throw new PdpFailure("没有配置 OAuth2 令牌地址");
        }
        if (config.clientId() == null || config.clientId().isBlank()) {
            throw new PdpFailure("没有配置 OAuth2 客户端 ID");
        }
        String key = config.companyId() + "|" + config.tokenUrl() + "|" + config.clientId();
        Token cached = tokens.get(key);
        if (cached != null && cached.until().isAfter(Instant.now())) {
            return cached.value();
        }
        String secret;
        try {
            secret = cipher.decrypt(config.secretCipher());
        } catch (IllegalStateException e) {
            throw new PdpFailure("凭据无法解密，请重新填写");
        }
        URI uri = target(config.tokenUrl(), config.allowPrivate());
        StringBuilder form = new StringBuilder("grant_type=client_credentials&client_id=")
                .append(URLEncoder.encode(config.clientId(), StandardCharsets.UTF_8))
                .append("&client_secret=").append(URLEncoder.encode(secret, StandardCharsets.UTF_8));
        if (config.scope() != null && !config.scope().isBlank()) {
            form.append("&scope=").append(URLEncoder.encode(config.scope().strip(), StandardCharsets.UTF_8));
        }
        Duration timeout = Duration.ofMillis(Math.max(200, Math.min(config.timeoutMs(), 30_000)));
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8)).build();
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new PdpFailure("获取 OAuth2 令牌超时");
        } catch (IOException e) {
            throw new PdpFailure("获取 OAuth2 令牌失败");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PdpFailure("被中断");
        }
        String text;
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_BODY + 1);
            if (bytes.length > MAX_BODY) {
                throw new PdpFailure("OAuth2 令牌响应过大");
            }
            text = new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new PdpFailure("读取 OAuth2 令牌响应失败");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new PdpFailure("OAuth2 令牌接口返回 HTTP " + response.statusCode());
        }
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (IOException e) {
            throw new PdpFailure("OAuth2 令牌响应不是 JSON");
        }
        String token = root == null ? "" : root.path("access_token").asText("");
        if (token.isBlank()) {
            throw new PdpFailure("OAuth2 令牌响应缺少 access_token");
        }
        long expiresIn = root.path("expires_in").asLong(300);
        if (expiresIn <= 0) {
            expiresIn = 300;
        }
        tokens.put(key, new Token(token, Instant.now().plusSeconds(Math.max(5, expiresIn - 30))));
        return token;
    }

    static ObjectNode payload(PermissionProviderConfig config, PermissionRequest request, String relation) {
        ObjectNode root = JSON.createObjectNode();
        root.put("requestId", "dec_" + UUID.randomUUID());
        root.put("companyId", config.companyId());
        root.put("action", request.action());
        Subject s = request.subject();
        root.set("subject", subjectNode(config, s));
        if (s.agentId() != null) {
            root.putObject("agent").put("id", s.agentId());
        }
        root.set("resource", resourceNode(request, relation));
        root.set("context", JSON.valueToTree(new TreeMap<>(request.context())));
        return root;
    }

    static ObjectNode subjectNode(PermissionProviderConfig config, Subject s) {
        ObjectNode subject = JSON.createObjectNode();
        subject.put("type", "USER");
        subject.put("id", s.userId());
        ObjectNode ids = subject.putObject("externalIds");
        Set<String> mapped = Set.copyOf(PermissionAdminService.mappedIds(config));
        new TreeMap<>(s.externalIds()).forEach((k, v) -> {
            boolean profile = PROFILE_IDS.contains(k);
            if ((profile && mapped.contains(k)) || (!profile && mapped.contains("sso"))) {
                ids.put(k, v);
            }
        });
        array(subject.putArray("roles"), s.roles());
        array(subject.putArray("departments"), s.departments());
        array(subject.putArray("groups"), s.groups());
        return subject;
    }

    static ObjectNode resourceNode(PermissionRequest request, String relation) {
        ObjectNode resource = JSON.createObjectNode();
        resource.put("type", request.resource().type());
        resource.put("id", request.resource().id());
        resource.set("attributes", JSON.valueToTree(new TreeMap<>(request.resource().attributes())));
        resource.put("subjectRelation", relation == null ? "none" : relation);
        return resource;
    }

    /** The body one call sends, shaped for the preset the company picked. */
    static ObjectNode body(PermissionProviderConfig config, PermissionRequest request, String relation) {
        return switch (config.presetOrDefault()) {
            case PermissionProviderConfig.PRESET_OPA -> {
                ObjectNode root = JSON.createObjectNode();
                root.set("input", payload(config, request, relation));
                yield root;
            }
            case PermissionProviderConfig.PRESET_OPENFGA -> openFgaBody(config, request, relation);
            case PermissionProviderConfig.PRESET_CEDAR -> cedarBody(config, request, relation);
            default -> payload(config, request, relation);
        };
    }

    /**
     * OpenFGA /check: the check URL (with the store and model in it) is the configured address. user = user:<id>,
     * relation = the subject's relation (the action when there is none), object = <type>:<id>; the rest of the facts
     * ride in the condition context so the model's conditions can use them.
     */
    static ObjectNode openFgaBody(PermissionProviderConfig config, PermissionRequest request, String relation) {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode tuple = root.putObject("tuple_key");
        tuple.put("user", "user:" + request.subject().userId());
        tuple.put("relation", relation == null || relation.isBlank() || "none".equals(relation)
                ? request.action() : relation);
        tuple.put("object", request.resource().type() + ":" + request.resource().id());
        ObjectNode ctx = root.putObject("context");
        ctx.put("action", request.action());
        ctx.set("subject", subjectNode(config, request.subject()));
        ctx.set("resource", resourceNode(request, relation));
        ctx.set("requestContext", JSON.valueToTree(new TreeMap<>(request.context())));
        return root;
    }

    /** Cedar authorization service: principal User::"<id>", action Action::"<action>", resource <Type>::"<id>". */
    static ObjectNode cedarBody(PermissionProviderConfig config, PermissionRequest request, String relation) {
        ObjectNode root = JSON.createObjectNode();
        root.put("principal", "User::\"" + cedarName(request.subject().userId()) + "\"");
        root.put("action", "Action::\"" + cedarName(request.action()) + "\"");
        root.put("resource", cedarType(request.resource().type()) + "::\""
                + cedarName(request.resource().id()) + "\"");
        ObjectNode ctx = root.putObject("context");
        ctx.set("subject", subjectNode(config, request.subject()));
        ctx.set("resourceAttributes", JSON.valueToTree(new TreeMap<>(request.resource().attributes())));
        ctx.put("subjectRelation", relation == null ? "none" : relation);
        ctx.set("requestContext", JSON.valueToTree(new TreeMap<>(request.context())));
        return root;
    }

    /** A Cedar uid component: anything outside letters, digits, _ and - becomes _. */
    private static String cedarName(String raw) {
        return raw == null ? "" : raw.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static String cedarType(String type) {
        String t = cedarName(type == null || type.isBlank() ? "Resource" : type);
        return Character.isLetter(t.charAt(0)) ? t : "T_" + t;
    }

    private static void array(ArrayNode node, Set<String> values) {
        values.stream().sorted().forEach(node::add);
    }

    static Decision parse(String text, PermissionProviderConfig config) throws PdpFailure {
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (IOException e) {
            throw new PdpFailure("响应不是 JSON");
        }
        if (root == null || !root.isObject()) {
            throw new PdpFailure("响应格式不对");
        }
        return switch (config.presetOrDefault()) {
            case PermissionProviderConfig.PRESET_OPA -> parseOpa(root, config);
            case PermissionProviderConfig.PRESET_OPENFGA -> parseOpenFga(root);
            case PermissionProviderConfig.PRESET_CEDAR -> parseCedar(root);
            default -> parseStandard(root, config);
        };
    }

    /** OPA Data API: the policy's result is a boolean, or an object with decision / allow plus the optional fields. */
    private static Decision parseOpa(JsonNode root, PermissionProviderConfig config) throws PdpFailure {
        JsonNode result = root.path("result");
        if (result.isBoolean()) {
            return result.asBoolean()
                    ? Decision.allow(Decision.SOURCE_EXTERNAL, "OPA 允许", null)
                    : Decision.deny(Decision.SOURCE_EXTERNAL, "OPA 拒绝", null);
        }
        if (result.isObject()) {
            if (result.has("decision")) {
                return parseStandard(result, config);
            }
            if (result.path("allow").isBoolean()) {
                ObjectNode as = ((ObjectNode) result).deepCopy();
                as.put("decision", result.path("allow").asBoolean() ? "allow" : "deny");
                return parseStandard(as, config);
            }
        }
        throw new PdpFailure("result 只能是布尔值或 {decision/allow, reason, ttlSeconds, obligations}");
    }

    private static Decision parseOpenFga(JsonNode root) throws PdpFailure {
        JsonNode allowed = root.path("allowed");
        if (!allowed.isBoolean()) {
            throw new PdpFailure("响应缺少 allowed");
        }
        return allowed.asBoolean()
                ? Decision.allow(Decision.SOURCE_EXTERNAL, "OpenFGA 允许", null)
                : Decision.deny(Decision.SOURCE_EXTERNAL, "OpenFGA 拒绝", null);
    }

    private static Decision parseCedar(JsonNode root) throws PdpFailure {
        String decision = root.path("decision").asText("");
        boolean allowed;
        if ("allow".equalsIgnoreCase(decision)) {
            allowed = true;
        } else if ("deny".equalsIgnoreCase(decision)) {
            allowed = false;
        } else {
            throw new PdpFailure("decision 只能是 Allow 或 Deny");
        }
        StringBuilder reason = new StringBuilder();
        JsonNode reasons = root.path("diagnostics").path("reason");
        if (reasons.isArray()) {
            for (JsonNode r : reasons) {
                if (!reason.isEmpty()) {
                    reason.append("; ");
                }
                reason.append(r.asText());
            }
        }
        String why = reason.isEmpty() ? null : reason.substring(0, Math.min(500, reason.length()));
        return allowed ? Decision.allow(Decision.SOURCE_EXTERNAL, why == null ? "Cedar 允许" : why, null)
                : Decision.deny(Decision.SOURCE_EXTERNAL, why == null ? "Cedar 拒绝" : why, null);
    }

    private static Decision parseStandard(JsonNode root, PermissionProviderConfig config) throws PdpFailure {
        String decision = root.path("decision").asText("");
        boolean allowed;
        if ("allow".equalsIgnoreCase(decision)) {
            allowed = true;
        } else if ("deny".equalsIgnoreCase(decision)) {
            allowed = false;
        } else {
            throw new PdpFailure("decision 只能是 allow 或 deny");
        }
        String reason = root.path("reason").asText("");
        if (reason.length() > 500) {
            reason = reason.substring(0, 500);
        }
        List<Obligation> obligations = new ArrayList<>();
        for (JsonNode o : root.path("obligations")) {
            String type = o.path("type").asText("");
            if (!OBLIGATIONS.contains(type)) {
                // An obligation this platform cannot carry out: refuse rather than ignore (M4).
                log.warn("unknown obligation from the company's permission system, denying: {}", type);
                return Decision.deny(Decision.SOURCE_EXTERNAL, "无法识别的义务：" + type, null);
            }
            if (Obligation.MAX_RESULT_BYTES.equals(type) && o.path("value").canConvertToLong()
                    && o.path("value").asLong() > 0) {
                obligations.add(Obligation.maxResultBytes(o.path("value").asLong()));
            } else if (Obligation.REQUIRE_CONFIRM.equals(type)) {
                obligations.add(Obligation.requireConfirm());
            }
        }
        long ttlSeconds = root.path("ttlSeconds").asLong(0);
        Duration ttl = Duration.ofSeconds(Math.max(0, ttlSeconds));
        Duration cap = Duration.ofMillis(Math.max(0, config.cacheTtlMs()));
        if (ttl.compareTo(cap) > 0) {
            ttl = cap;
        }
        String why = reason.isBlank() ? (allowed ? "公司权限系统允许" : "公司权限系统拒绝") : reason;
        Decision d = allowed ? Decision.allow(Decision.SOURCE_EXTERNAL, why, null)
                : Decision.deny(Decision.SOURCE_EXTERNAL, why, null);
        return d.withObligations(obligations).withTtl(allowed ? ttl : Duration.ZERO);
    }

    static String cacheKey(PermissionRequest request, String relation) {
        Subject s = request.subject();
        return String.join("|", s.userId(), String.valueOf(s.agentId()), request.action(),
                request.resource().type(), request.resource().id(),
                new TreeMap<>(request.resource().attributes()).toString(), new TreeMap<>(request.context()).toString(),
                String.valueOf(relation), new java.util.TreeSet<>(s.roles()).toString(),
                new java.util.TreeSet<>(s.departments()).toString(), new java.util.TreeSet<>(s.groups()).toString());
    }
}
