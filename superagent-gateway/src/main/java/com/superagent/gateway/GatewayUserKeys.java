package com.superagent.gateway;

import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.gateway.GatewayUserKey;
import com.superagent.core.gateway.GatewayUserKeyStore;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * One person's internal gateway key ({@code company + user}): issued on first need, long-lived until rotated or
 * revoked, revoked for good when the person leaves. Only the hash is stored, so the plaintext is shown once, when the
 * key is created. Revoking or rotating a key ends that person's outstanding run tokens too: a run token stands for a
 * person's key, not beside it.
 */
@Service
public class GatewayUserKeys {

    private static final String PREFIX = "sa_gk_";
    private static final HexFormat HEX = HexFormat.of();

    private final GatewayUserKeyStore store;
    private final ModelRunGrants grants;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private AuditRecorder audit; // null in tests: nothing to record

    public GatewayUserKeys(GatewayUserKeyStore store, ModelRunGrants grants, Clock clock) {
        this.store = store;
        this.grants = grants;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    /** The plaintext is returned exactly once; only its hash is kept. */
    public record Issued(String plaintext, GatewayUserKey key) {
    }

    /** The person's active key, issuing one the first time they need it. */
    public GatewayUserKey ensure(String userId) {
        requireUser(userId);
        Optional<GatewayUserKey> active = store.findActive(userId);
        if (active.isPresent()) {
            return active.get();
        }
        try {
            return issue(userId).key();
        } catch (DuplicateKeyException raced) { // another caller issued it first
            return store.findActive(userId).orElseThrow(() -> raced);
        }
    }

    /** Replaces the person's active key (issuing one if they had none); the old one and its run tokens stop working. */
    public Issued rotate(String userId, String actor) {
        requireUser(userId);
        Instant now = clock.instant();
        Optional<GatewayUserKey> old = store.findActive(userId);
        old.ifPresent(k -> {
            store.save(k.rotated(now));
            grants.revokeByUserKey(k.id());
        });
        Issued issued = issue(userId);
        record(actor, "gateway.key.rotate", issued.key(), "previous=" + old.map(GatewayUserKey::id).orElse("-"));
        return issued;
    }

    /** Takes the person's active key away; their run tokens end with it. Idempotent. */
    public void revoke(String userId, String actor) {
        requireUser(userId);
        store.findActive(userId).ifPresent(k -> revokeNow(k, actor));
    }

    /** Resolves what a presented key stands for; a revoked / rotated / unknown one resolves to empty. */
    public Optional<GatewayUserKey> authenticate(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return Optional.empty();
        }
        return store.findByHash(hash(plaintext))
                .filter(GatewayUserKey::active)
                .map(k -> {
                    Instant now = clock.instant();
                    store.touch(k.id(), now);
                    return k.usedAt(now);
                });
    }

    /** The active key of each person in the current company. */
    public List<GatewayUserKey> activeKeys() {
        return store.listAll().stream().filter(GatewayUserKey::active).toList();
    }

    /** A departure revokes the person's key and everything their run tokens still stand for. */
    @EventListener
    public void onLeft(EmployeeLeft left) {
        TenantContext.run(left.companyId(), () -> store.findActive(left.userId())
                .ifPresent(k -> revokeNow(k, AuditRecorder.SYSTEM)));
    }

    private void revokeNow(GatewayUserKey key, String actor) {
        if (!key.active()) {
            return;
        }
        store.save(key.revoked(clock.instant()));
        grants.revokeByUserKey(key.id());
        record(actor, "gateway.key.revoke", key, "");
    }

    private Issued issue(String userId) {
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String plaintext = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        GatewayUserKey key = new GatewayUserKey(UUID.randomUUID().toString(), userId, hash(plaintext),
                clock.instant(), null, null, null);
        store.save(key);
        record(AuditRecorder.SYSTEM, "gateway.key.issue", key, "auto");
        return new Issued(plaintext, key);
    }

    private void record(String actor, String action, GatewayUserKey key, String detail) {
        if (audit != null && actor != null) {
            audit.record(actor, action, "gateway_user_key", key.id(), key.userId(), detail);
        }
    }

    private static void requireUser(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is required");
        }
    }

    static String hash(String plaintext) {
        try {
            return HEX.formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(plaintext.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
