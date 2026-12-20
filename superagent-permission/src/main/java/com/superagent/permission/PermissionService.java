package com.superagent.permission;

import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionProviderStore;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.permission.PermissionRuleStore;
import com.superagent.core.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The platform's single authorization entry point (docs/superagent-permission.html). Callers assemble a
 * {@link PermissionRequest} with the facts they hold (the resource, its relation to the subject, context); the
 * decision comes from the company's permission source: built-in rules or the company's own PDP.
 *
 * <p>Fail-closed: an unknown resource type or action, a missing subject, an unavailable external PDP or a rule with
 * no matching allow all deny. Rule changes are picked up at once on this node after {@link #invalidate()}, and on
 * every other node within {@link #MAX_AGE}.
 */
@Service
public class PermissionService {

    private final ResourceTypeRegistry types;
    private final PermissionRuleStore rules;
    private final PermissionProviderStore providers;
    private final BuiltinPolicyProvider builtin = new BuiltinPolicyProvider();
    private ExternalPdpClient external; // null in tests: an external source then denies
    private final AtomicLong generation = new AtomicLong();
    private final Map<String, Snapshot> snapshots = new ConcurrentHashMap<>();

    public PermissionService(ResourceTypeRegistry types, PermissionRuleStore rules, PermissionProviderStore providers) {
        this.types = types;
        this.rules = rules;
        this.providers = providers;
    }

    /**
     * How long one node trusts what it loaded: another router's change only invalidates that router, so every node
     * re-reads after this at the latest.
     */
    static final java.time.Duration MAX_AGE = java.time.Duration.ofSeconds(10);

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setExternal(ExternalPdpClient external) {
        this.external = external;
    }

    private record Snapshot(long generation, java.time.Instant loadedAt, PermissionProviderConfig config,
                            List<PermissionRule> rules) {
    }

    /** The decision for one request. */
    public Decision check(PermissionRequest request) {
        return decide(request, false);
    }

    /** As {@link #check}, always reading the current configuration and rules; used by the administrator's simulator. */
    public Decision explain(PermissionRequest request) {
        return decide(request, true);
    }

    /**
     * One decision per request, in order; for filtering a list (nothing is cached as a security boundary). When the
     * company's own PDP decides, the questions are asked in one batch request (the PDP may answer them one by one
     * instead); local deny rules still apply when the company turned that on.
     */
    public List<Decision> checkBatch(List<PermissionRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return new ArrayList<>();
        }
        List<Decision> decisions = new ArrayList<>(java.util.Collections.nCopies(requests.size(), (Decision) null));
        String company = TenantContext.require();
        Snapshot snapshot = snapshot(company, false);
        if (!snapshot.config().external() || external == null) {
            for (int i = 0; i < requests.size(); i++) {
                decisions.set(i, decide(requests.get(i), false));
            }
            return decisions;
        }
        List<ExternalPdpClient.Ask> asks = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < requests.size(); i++) {
            PermissionRequest request = requests.get(i);
            Decision bad = hardChecks(request);
            if (bad != null) {
                decisions.set(i, bad);
                continue;
            }
            ResourceType type = types.find(request.resource().type()).orElseThrow();
            String relation = type.relationResolver().resolve(request.subject(), request.resource());
            asks.add(new ExternalPdpClient.Ask(request, relation));
            indexes.add(i);
        }
        if (asks.isEmpty()) {
            return decisions;
        }
        List<Decision> results = asks.size() == 1
                ? List.of(external.decide(company, snapshot.config(), asks.get(0).request(), asks.get(0).relation()))
                : external.decideBatch(company, snapshot.config(), asks);
        for (int k = 0; k < asks.size(); k++) {
            PermissionRequest request = asks.get(k).request();
            Decision decision = results.get(k);
            if (decision.allowed() && snapshot.config().localDeny()) {
                String deniedBy = builtin.denyRule(request, snapshot.rules());
                if (deniedBy != null) {
                    decision = Decision.deny(Decision.SOURCE_BUILTIN,
                            "公司权限系统允许，但被本地规则 " + deniedBy + " 禁止", deniedBy);
                }
            }
            decisions.set(indexes.get(k), decision);
        }
        return decisions;
    }

    /** The current company's configuration or rules changed (or identity attributes did): reload them from now on. */
    public void invalidate() {
        invalidate(null);
    }

    public void invalidate(String companyId) {
        generation.incrementAndGet();
        if (companyId == null) {
            snapshots.clear();
        } else {
            snapshots.remove(companyId);
        }
        if (external != null) {
            external.clear(companyId);
        }
    }

    /** The hard rules a request must pass before any policy is asked; null when it may go on. */
    private Decision hardChecks(PermissionRequest request) {
        if (request == null || request.subject() == null) {
            return Decision.deny(Decision.SOURCE_HARD, "没有主体", null);
        }
        if (request.resource() == null || request.resource().type() == null || request.resource().type().isBlank()) {
            return Decision.deny(Decision.SOURCE_HARD, "没有资源类型", null);
        }
        if (request.resource().id() == null || request.resource().id().isBlank()) {
            return Decision.deny(Decision.SOURCE_HARD, "资源缺少标识", null);
        }
        if (request.action() == null || request.action().isBlank()) {
            return Decision.deny(Decision.SOURCE_HARD, "缺少动作", null);
        }
        ResourceType type = types.find(request.resource().type()).orElse(null);
        if (type == null) {
            return Decision.deny(Decision.SOURCE_HARD, "未知资源类型：" + request.resource().type(), null);
        }
        if (!type.actions().isEmpty() && !type.actions().contains(request.action())) {
            return Decision.deny(Decision.SOURCE_HARD, "资源类型不支持动作：" + request.action(), null);
        }
        return null;
    }

    private Decision decide(PermissionRequest request, boolean fresh) {
        String company = TenantContext.require();
        Decision bad = hardChecks(request);
        if (bad != null) {
            return bad;
        }
        ResourceType type = types.find(request.resource().type()).orElseThrow();
        // Always resolved here from the owning module's facts, never taken from the caller.
        String relation = type.relationResolver().resolve(request.subject(), request.resource());
        Snapshot snapshot = snapshot(company, fresh);
        if (snapshot.config().external()) {
            if (external == null) {
                return Decision.deny(Decision.SOURCE_EXTERNAL, "公司权限系统没有接入", null);
            }
            Decision decision = external.decide(company, snapshot.config(), request, relation);
            if (decision.allowed() && snapshot.config().localDeny()) {
                // Mixed mode: the company's PDP decides allows, and the built-in deny rules still refuse.
                String deniedBy = builtin.denyRule(request, snapshot.rules());
                if (deniedBy != null) {
                    return Decision.deny(Decision.SOURCE_BUILTIN, "公司权限系统允许，但被本地规则 " + deniedBy + " 禁止",
                            deniedBy);
                }
            }
            return decision;
        }
        return builtin.evaluate(request, type, relation, snapshot.rules());
    }

    private Snapshot snapshot(String company, boolean fresh) {
        long current = generation.get();
        Snapshot known = fresh ? null : snapshots.get(company);
        if (known != null && known.generation() == current
                && known.loadedAt().plus(MAX_AGE).isAfter(java.time.Instant.now())) {
            return known;
        }
        PermissionProviderConfig config = providers.find()
                .orElseGet(() -> PermissionProviderConfig.builtin(company));
        List<PermissionRule> list = rules.list();
        Snapshot loaded = new Snapshot(current, java.time.Instant.now(), config, List.copyOf(list));
        snapshots.put(company, loaded);
        return loaded;
    }
}
