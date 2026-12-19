package com.superagent.platform.provider;

import com.superagent.core.chat.RunCredential;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.gateway.ManagedRun;
import com.superagent.core.gateway.ModelRunLease;
import com.superagent.core.gateway.ModelRunLeaseService;
import com.superagent.core.gateway.RunAttribution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Builds the {@link RunCredential} a CLI process should see: a gateway base URL + opaque run token for every CLI
 * whose protocol the gateway proxies (the company Key stays on the control plane), the company Key directly for the
 * rest.
 */
@Component
public class ManagedRunFactory {

    private final CredentialService credentials;
    private ModelRunLeaseService leases;

    /**
     * {@code @Lazy}: CredentialService → ProviderInferenceProbe → this factory would otherwise cycle at startup.
     */
    public ManagedRunFactory(@Lazy CredentialService credentials) {
        this.credentials = credentials;
    }

    @Autowired(required = false)
    public void setLeases(ModelRunLeaseService leases) {
        this.leases = leases;
    }

    /**
     * @param turnId chat {@code userMessageId} or task id for this execution
     * @param payerUserId who the tokens are billed to
     */
    public ManagedRun open(String cli, String turnId, String payerUserId, String model) {
        return open(cli, turnId, payerUserId, model, RunAttribution.NONE);
    }

    public ManagedRun open(String cli, String turnId, String payerUserId, String model, RunAttribution attribution) {
        return open(cli, turnId, UUID.randomUUID().toString(), payerUserId, model, Duration.ofHours(2), attribution);
    }

    public ManagedRun open(String cli, String turnId, String runId, String payerUserId, String model, Duration ttl) {
        return open(cli, turnId, runId, payerUserId, model, ttl, RunAttribution.NONE);
    }

    public ManagedRun open(String cli, String turnId, String runId, String payerUserId, String model, Duration ttl,
                           RunAttribution attribution) {
        CredentialService.Choice choice = "codex".equals(cli) ? credentials.current(cli, model) : credentials.current(cli);
        if (leases == null || !leases.serves(cli)) {
            return ManagedRun.legacy(choice.credential());
        }
        RunCredential company = choice.credential();
        if (company == null || company.apiKey() == null || company.apiKey().isBlank()) {
            throw new ForbiddenException("本公司还没有配置 " + cli + " 的 API Key：模型网关不能使用机器上的登录态");
        }
        ModelRunLease lease = attribution == null || attribution.equals(RunAttribution.NONE)
                ? leases.issue(turnId, runId, payerUserId, cli, model, ttl)
                : leases.issue(turnId, runId, payerUserId, cli, model, ttl, attribution);
        return ManagedRun.ofLease(lease);
    }

    /** A CLI taken back after a restart holds the token stored as {@code standingHash}: it stands for {@code run}'s. */
    public void standIn(String standingHash, ManagedRun run, String worker) {
        if (leases != null && run != null && run.managed()) {
            leases.standIn(standingHash, run.revokeToken(), worker);
        }
    }

    /** Whether the gateway proxies this CLI (so its runs go through the gateway). */
    public boolean serves(String cli) {
        return leases != null && leases.serves(cli);
    }
}
