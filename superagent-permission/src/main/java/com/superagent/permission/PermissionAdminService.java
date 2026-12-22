package com.superagent.permission;

import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What an administrator does with the company's permissions: choose its permission source, manage built-in rules,
 * and try a decision out (the simulator never carries anything out). Every change is audited and takes effect at once.
 */
@Service
public class PermissionAdminService {

    private static final Set<String> SUBJECT_TYPES = Set.of(PermissionRule.SUBJECT_ALL, PermissionRule.SUBJECT_ROLE,
            PermissionRule.SUBJECT_DEPARTMENT, PermissionRule.SUBJECT_GROUP, PermissionRule.SUBJECT_USER,
            PermissionRule.SUBJECT_AGENT);
    /** External identifiers the company may choose to send to its own permission system. */
    public static final Set<String> MAPPABLE_IDS = Set.of("phone", "email", "employeeId", "username", "sso");
    private static final Pattern RESOURCE_ID = Pattern.compile("[A-Za-z0-9_.:@/-]{1,199}\\*?|\\*");
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    private final PermissionService permissions;
    private final PermissionRuleStore rules;
    private final PermissionProviderStore providers;
    private final ResourceTypeRegistry types;
    private final SubjectResolver subjects;
    private AuditRecorder audit; // null in tests
    private ExternalPdpClient external; // null in tests that don't reach a PDP
    private com.superagent.core.security.SecretCipher cipher; // null in tests that store no credential

    public PermissionAdminService(PermissionService permissions, PermissionRuleStore rules,
                                  PermissionProviderStore providers, ResourceTypeRegistry types,
                                  SubjectResolver subjects) {
        this.permissions = permissions;
        this.rules = rules;
        this.providers = providers;
        this.types = types;
        this.subjects = subjects;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    @Autowired(required = false)
    void setExternal(ExternalPdpClient external) {
        this.external = external;
    }

    @Autowired(required = false)
    void setCipher(com.superagent.core.security.SecretCipher cipher) {
        this.cipher = cipher;
    }

    /** The resource types modules registered, sorted by name. */
    public List<ResourceType> resourceTypes() {
        return types.all().stream().sorted(Comparator.comparing(ResourceType::type)).toList();
    }

    // --- permission source ---

    public PermissionProviderConfig provider() {
        return providers.find().orElseGet(() -> PermissionProviderConfig.builtin(TenantContext.require()));
    }

    /** The company's permission source as an administrator sets it; a blank secret keeps the stored one. */
    public record ProviderInput(String mode, String endpoint, String authType, String secret, Long timeoutMs,
                                Long cacheTtlMs, Boolean allowPrivate, List<String> mappedIds, Boolean localDeny,
                                String preset, String tokenUrl, String clientId, String scope) {
        public ProviderInput(String mode, String endpoint, String authType, String secret, Long timeoutMs,
                             Long cacheTtlMs, Boolean allowPrivate, List<String> mappedIds) {
            this(mode, endpoint, authType, secret, timeoutMs, cacheTtlMs, allowPrivate, mappedIds, null, null,
                    null, null, null);
        }

        public ProviderInput(String mode, String endpoint, String authType, String secret, Long timeoutMs,
                             Long cacheTtlMs, Boolean allowPrivate, List<String> mappedIds, Boolean localDeny) {
            this(mode, endpoint, authType, secret, timeoutMs, cacheTtlMs, allowPrivate, mappedIds, localDeny, null,
                    null, null, null);
        }

        public ProviderInput(String mode, String endpoint, String authType, String secret, Long timeoutMs,
                             Long cacheTtlMs, Boolean allowPrivate, List<String> mappedIds, Boolean localDeny,
                             String preset) {
            this(mode, endpoint, authType, secret, timeoutMs, cacheTtlMs, allowPrivate, mappedIds, localDeny, preset,
                    null, null, null);
        }
    }

    private static final Set<String> AUTH_TYPES = Set.of("NONE", "BEARER", "API_KEY", "OAUTH2");
    private static final Set<String> PRESETS = Set.of(PermissionProviderConfig.PRESET_STANDARD,
            PermissionProviderConfig.PRESET_OPA, PermissionProviderConfig.PRESET_OPENFGA,
            PermissionProviderConfig.PRESET_CEDAR);

    /** Built-in mode with these identifiers; the endpoint and credential of an external source are dropped. */
    public PermissionProviderConfig saveProvider(String mode, List<String> mappedIds, String actor) {
        return saveProvider(new ProviderInput(mode, null, null, null, null, null, null, mappedIds, null, null), actor);
    }

    /**
     * Saves the company's permission source: the built-in rules, or the company's own PDP. Switching to an external
     * PDP takes effect at once, so an unreachable one denies everything until fixed; test it first.
     */
    public PermissionProviderConfig saveProvider(ProviderInput in, String actor) {
        String m = in == null || in.mode() == null || in.mode().isBlank()
                ? PermissionProviderConfig.BUILTIN : in.mode().strip().toUpperCase(Locale.ROOT);
        if (!PermissionProviderConfig.BUILTIN.equals(m) && !PermissionProviderConfig.EXTERNAL.equals(m)) {
            throw new IllegalArgumentException("未知的权限来源：" + in.mode());
        }
        List<String> ids = in == null || in.mappedIds() == null ? List.of()
                : in.mappedIds().stream().map(String::strip).distinct().toList();
        for (String id : ids) {
            if (!MAPPABLE_IDS.contains(id)) {
                throw new IllegalArgumentException("不支持的外部标识：" + id);
            }
        }
        PermissionProviderConfig current = provider();
        long timeout = in == null || in.timeoutMs() == null ? current.timeoutMs() : in.timeoutMs();
        long cacheTtl = in == null || in.cacheTtlMs() == null ? current.cacheTtlMs() : in.cacheTtlMs();
        if (timeout < 200 || timeout > 30_000) {
            throw new IllegalArgumentException("超时需在 200 到 30000 毫秒之间");
        }
        if (cacheTtl < 0 || cacheTtl > 300_000) {
            throw new IllegalArgumentException("缓存上限需在 0 到 300000 毫秒之间");
        }
        String endpoint = null;
        String authType = "NONE";
        String secretCipher = null;
        boolean allowPrivate = false;
        boolean localDeny = false;
        String preset = PermissionProviderConfig.PRESET_STANDARD;
        String tokenUrl = null;
        String clientId = null;
        String scope = null;
        if (PermissionProviderConfig.EXTERNAL.equals(m)) {
            localDeny = in.localDeny() == null ? current.localDeny() : in.localDeny();
            preset = in.preset() == null || in.preset().isBlank() ? current.presetOrDefault()
                    : in.preset().strip().toUpperCase(Locale.ROOT);
            if (!PRESETS.contains(preset)) {
                throw new IllegalArgumentException("不支持的 PDP 协议：" + in.preset());
            }
            endpoint = in.endpoint() == null ? current.endpoint() : in.endpoint().strip();
            if (endpoint == null || endpoint.isBlank()) {
                throw new IllegalArgumentException("请填写公司权限系统的地址");
            }
            allowPrivate = in.allowPrivate() == null ? current.allowPrivate() : in.allowPrivate();
            authType = in.authType() == null || in.authType().isBlank()
                    ? (current.authType() == null ? "NONE" : current.authType())
                    : in.authType().strip().toUpperCase(Locale.ROOT);
            if (!AUTH_TYPES.contains(authType)) {
                throw new IllegalArgumentException("不支持的认证方式：" + in.authType());
            }
            if ("OAUTH2".equals(authType)) {
                tokenUrl = in.tokenUrl() == null ? current.tokenUrl() : in.tokenUrl().strip();
                if (tokenUrl == null || tokenUrl.isBlank()) {
                    throw new IllegalArgumentException("请填写 OAuth2 令牌地址");
                }
                clientId = in.clientId() == null ? current.clientId() : in.clientId().strip();
                if (clientId == null || clientId.isBlank()) {
                    throw new IllegalArgumentException("请填写 OAuth2 客户端 ID");
                }
                scope = in.scope() == null ? current.scope() : in.scope().strip();
                if (scope != null && scope.isBlank()) {
                    scope = null;
                }
                try {
                    ExternalPdpClient.target(tokenUrl, allowPrivate);
                } catch (ExternalPdpClient.PdpFailure e) {
                    throw new IllegalArgumentException("OAuth2 令牌地址不可用：" + e.getMessage());
                }
            }
            PermissionProviderConfig probe = new PermissionProviderConfig(TenantContext.require(), m, endpoint,
                    authType, null, timeout, cacheTtl, allowPrivate, localDeny, null, null, null, preset, tokenUrl,
                    clientId, scope);
            try {
                ExternalPdpClient.target(probe);
            } catch (ExternalPdpClient.PdpFailure e) {
                throw new IllegalArgumentException("地址不可用：" + e.getMessage());
            }
            if (!"NONE".equals(authType)) {
                boolean sameTarget = current.external() && authType.equals(current.authType())
                        && endpoint.equals(current.endpoint())
                        && java.util.Objects.equals(tokenUrl, current.tokenUrl())
                        && java.util.Objects.equals(clientId, current.clientId());
                if (in.secret() != null && !in.secret().isBlank()) {
                    if (cipher == null) {
                        throw new IllegalStateException("没有可用的加密组件，无法保存凭据");
                    }
                    secretCipher = cipher.encrypt(in.secret().strip());
                } else if (sameTarget) {
                    // The credential stays only while it goes to the same address: a new address needs it typed
                    // again, or anyone who can edit the config could point it at their own server and collect it.
                    secretCipher = current.secretCipher();
                }
                if (secretCipher == null) {
                    throw new IllegalArgumentException(endpoint.equals(current.endpoint())
                            ? "请填写凭据" : "修改地址时需要重新填写凭据");
                }
            }
        }
        PermissionProviderConfig saved = providers.save(new PermissionProviderConfig(TenantContext.require(), m,
                endpoint, authType, secretCipher, timeout, cacheTtl, allowPrivate, localDeny, String.join(",", ids),
                actor, Instant.now(), preset, tokenUrl, clientId, scope));
        permissions.invalidate(TenantContext.require());
        record(actor, "permission.provider", "permission_provider", saved.companyId(), m,
                "mode=" + m + (endpoint == null ? "" : " endpoint=" + endpoint + " auth=" + authType
                        + (allowPrivate ? " allowPrivate" : "") + (localDeny ? " localDeny" : "")
                        + (PermissionProviderConfig.PRESET_STANDARD.equals(preset) ? "" : " preset=" + preset))
                + " ids=" + String.join(",", ids));
        return saved;
    }

    /** Whether a secret is stored for the current source (never the secret itself). */
    public static boolean secretSet(PermissionProviderConfig config) {
        return config.secretCipher() != null && !config.secretCipher().isBlank();
    }

    /** The company PDP's health as this node sees it. */
    public ExternalPdpClient.Status externalStatus() {
        return external == null ? new ExternalPdpClient.Status(false, 0, null, null)
                : external.status(TenantContext.require());
    }

    /**
     * One call to the company's saved PDP with a sample question about {@code userId} (the admin's own account by
     * default): shows whether it answers a valid decision. Nothing is cached or carried out.
     */
    public Decision testExternal(String userId) {
        PermissionProviderConfig config = provider();
        if (!config.external()) {
            throw new IllegalArgumentException("当前使用内置权限，先选择并保存公司权限系统");
        }
        if (external == null) {
            throw new IllegalStateException("公司权限系统客户端不可用");
        }
        Subject subject = subjects.resolve(userId, null);
        PermissionRequest sample = new PermissionRequest(subject, "test",
                new ResourceRef("permission.test", "connection-test", Map.of()), Map.of("test", true));
        return external.probe(config, sample);
    }

    /** The identifiers chosen to be sent out, from the stored list. */
    public static List<String> mappedIds(PermissionProviderConfig config) {
        String raw = config.subjectMappingJson();
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(raw.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    // --- rules ---

    public List<PermissionRule> rules() {
        return rules.list();
    }

    public record RuleInput(String resourceType, String action, String resourceId, String subjectType,
                            String subjectId, String effect, String condition) {
        public RuleInput(String resourceType, String action, String resourceId, String subjectType, String subjectId,
                         String effect) {
            this(resourceType, action, resourceId, subjectType, subjectId, effect, null);
        }
    }

    public PermissionRule createRule(RuleInput input, String actor) {
        requireBuiltin();
        PermissionRule rule = validated(UUID.randomUUID().toString(), input, actor, null);
        PermissionRule saved = rules.save(rule);
        permissions.invalidate(TenantContext.require());
        record(actor, "permission.rule.create", "permission_rule", saved.id(), null, describe(saved));
        return saved;
    }

    public PermissionRule updateRule(String id, RuleInput input, String actor) {
        requireBuiltin();
        PermissionRule existing = rules.find(id).orElseThrow(() -> new NotFoundException("规则不存在"));
        PermissionRule saved = rules.save(validated(id, input, existing.createdBy(), existing.createdAt()));
        permissions.invalidate(TenantContext.require());
        record(actor, "permission.rule.update", "permission_rule", id, null,
                describe(existing) + " -> " + describe(saved));
        return saved;
    }

    public void deleteRule(String id, String actor) {
        requireBuiltin();
        PermissionRule existing = rules.find(id).orElseThrow(() -> new NotFoundException("规则不存在"));
        rules.delete(id);
        permissions.invalidate(TenantContext.require());
        record(actor, "permission.rule.delete", "permission_rule", id, null, describe(existing));
    }

    private void requireBuiltin() {
        if (provider().external()) {
            throw new IllegalArgumentException("当前由公司自己的权限系统判定，内置规则不生效，不能修改");
        }
    }

    private PermissionRule validated(String id, RuleInput in, String createdBy, Instant createdAt) {
        if (in == null) {
            throw new IllegalArgumentException("缺少规则内容");
        }
        ResourceType type = types.find(blankToNull(in.resourceType()))
                .orElseThrow(() -> new IllegalArgumentException("未知资源类型：" + in.resourceType()));
        String action = blankToNull(in.action()) == null ? PermissionRule.ANY_ACTION : in.action().strip();
        if (!PermissionRule.ANY_ACTION.equals(action) && !type.actions().isEmpty() && !type.actions().contains(action)) {
            throw new IllegalArgumentException("资源类型 " + type.type() + " 不支持动作：" + action);
        }
        String resourceId = blankToNull(in.resourceId()) == null ? PermissionRule.ANY_RESOURCE : in.resourceId().strip();
        if (!RESOURCE_ID.matcher(resourceId).matches()) {
            throw new IllegalArgumentException("资源标识不合法（可用 * 或以 * 结尾的前缀）：" + resourceId);
        }
        String subjectType = blankToNull(in.subjectType()) == null ? null : in.subjectType().strip().toUpperCase(Locale.ROOT);
        if (subjectType == null || !SUBJECT_TYPES.contains(subjectType)) {
            throw new IllegalArgumentException("未知主体类型：" + in.subjectType());
        }
        String subjectId = blankToNull(in.subjectId()) == null ? "" : in.subjectId().strip();
        if (!PermissionRule.SUBJECT_ALL.equals(subjectType) && subjectId.isEmpty()) {
            throw new IllegalArgumentException("请指定主体");
        }
        if (PermissionRule.SUBJECT_ALL.equals(subjectType)) {
            subjectId = "";
        }
        String effect = blankToNull(in.effect()) == null ? null : in.effect().strip().toLowerCase(Locale.ROOT);
        if (!PermissionRule.ALLOW.equals(effect) && !PermissionRule.DENY.equals(effect)) {
            throw new IllegalArgumentException("效果只能是 allow 或 deny");
        }
        String condition = validatedCondition(in.condition());
        Instant now = Instant.now();
        return new PermissionRule(id, TenantContext.require(), type.type(), action, resourceId, subjectType, subjectId,
                effect, createdBy, createdAt == null ? now : createdAt, now, condition);
    }

    /**
     * A rule's condition (ABAC): blank means none; otherwise a JSON object whose values are scalars or lists of
     * scalars, e.g. {@code {"runKind":"chat","risk":["write","destructive"]}}.
     */
    static String validatedCondition(String raw) {
        String condition = blankToNull(raw);
        if (condition == null) {
            return null;
        }
        if (condition.length() > 2000) {
            throw new IllegalArgumentException("条件太长（最多 2000 个字符）");
        }
        com.fasterxml.jackson.databind.JsonNode node;
        try {
            node = JSON.readTree(condition);
        } catch (Exception e) {
            throw new IllegalArgumentException("条件不是合法的 JSON：" + e.getMessage());
        }
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("条件必须是 JSON 对象，例如 {\"runKind\":\"chat\"}");
        }
        for (java.util.Iterator<com.fasterxml.jackson.databind.JsonNode> it = node.elements(); it.hasNext(); ) {
            com.fasterxml.jackson.databind.JsonNode v = it.next();
            if (v.isObject()) {
                throw new IllegalArgumentException("条件的值只能是字符串、数字、布尔值或它们的数组");
            }
            if (v.isArray()) {
                for (com.fasterxml.jackson.databind.JsonNode item : v) {
                    if (!item.isValueNode()) {
                        throw new IllegalArgumentException("条件的值只能是字符串、数字、布尔值或它们的数组");
                    }
                }
            }
        }
        return condition;
    }

    // --- policy packs (export / import of rules) ---

    public static final int POLICY_VERSION = 1;
    public static final int MAX_POLICY_RULES = 1000;

    /** Every stored rule, in a portable form (ids and timestamps are not carried). */
    public List<RuleInput> exportPolicy() {
        return rules.list().stream()
                .map(r -> new RuleInput(r.resourceType(), r.action(), r.resourceId(), r.subjectType(), r.subjectId(),
                        r.effect(), r.condition()))
                .toList();
    }

    public record ImportResult(int imported, int skipped) {
    }

    /**
     * Adds the rules of a policy pack to the company's rules; a rule identical to one already there (or earlier in
     * the pack) is skipped. The whole pack is validated before anything is written, so a bad rule changes nothing.
     */
    public ImportResult importPolicy(int version, List<RuleInput> inputs, String actor) {
        requireBuiltin();
        if (version != POLICY_VERSION) {
            throw new IllegalArgumentException("不支持的规则包版本：" + version);
        }
        List<RuleInput> list = inputs == null ? List.of() : inputs;
        if (list.size() > MAX_POLICY_RULES) {
            throw new IllegalArgumentException("规则包太大（最多 " + MAX_POLICY_RULES + " 条）");
        }
        List<PermissionRule> prepared = new java.util.ArrayList<>();
        for (RuleInput in : list) {
            prepared.add(validated(UUID.randomUUID().toString(), in, actor, null));
        }
        java.util.Set<String> known = new java.util.HashSet<>();
        rules.list().forEach(r -> known.add(ruleKey(r)));
        int imported = 0;
        int skipped = 0;
        for (PermissionRule rule : prepared) {
            if (!known.add(ruleKey(rule))) {
                skipped++;
                continue;
            }
            rules.save(rule);
            imported++;
        }
        permissions.invalidate(TenantContext.require());
        record(actor, "permission.policy.import", "permission_rule", "import", null,
                "imported=" + imported + " skipped=" + skipped);
        return new ImportResult(imported, skipped);
    }

    private static String ruleKey(PermissionRule r) {
        return String.join("\u0001", String.valueOf(r.resourceType()), String.valueOf(r.action()),
                String.valueOf(r.resourceId()), String.valueOf(r.subjectType()), String.valueOf(r.subjectId()),
                String.valueOf(r.effect()), String.valueOf(r.condition()));
    }

    // --- simulator ---

    public record Simulation(Subject subject, Decision decision) {
    }

    /** What would be decided for {@code userId} (optionally acting through {@code agentId}); nothing is carried out. */
    public Simulation simulate(String userId, String agentId, String resourceType, String resourceId, String action,
                               Map<String, Object> attributes) {
        Subject subject = subjects.resolve(userId, blankToNull(agentId));
        ResourceRef resource = new ResourceRef(resourceType, resourceId, attributes);
        Decision decision = permissions.explain(new PermissionRequest(subject, action, resource));
        return new Simulation(subject, decision);
    }

    private static String describe(PermissionRule r) {
        return r.effect() + " " + r.subjectType() + (r.subjectId().isEmpty() ? "" : ":" + r.subjectId())
                + " " + r.action() + " " + r.resourceType() + "/" + r.resourceId()
                + (r.condition() == null || r.condition().isBlank() ? "" : " if " + r.condition());
    }

    private void record(String actor, String action, String type, String id, String name, String detail) {
        if (audit != null) {
            audit.record(actor == null ? AuditRecorder.SYSTEM : actor, action, type, id, name, detail);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
