package com.superagent.platform.token;

import com.superagent.api.account.AccessTokenDto;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.token.ApiToken;
import com.superagent.core.token.ApiTokenStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Long-lived tokens for programmatic access: issued once and never shown again (only a hash is stored), scoped,
 * expiring, revocable, and revoked for good when the person leaves the company.
 */
@Service
public class ApiTokenService {

    /** What a token may be used for; unknown scopes are refused rather than stored. */
    public static final Set<String> SCOPES = Set.of("mcp", "api");
    private static final Duration DEFAULT_TTL = Duration.ofDays(90);
    private static final Duration MAX_TTL = Duration.ofDays(365);

    private final ApiTokenStore tokens;
    private AuditRecorder audit; // null in tests: nothing to record

    public ApiTokenService(ApiTokenStore tokens) {
        this.tokens = tokens;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    /** The plaintext is returned exactly once; only its hash is kept. */
    public record Issued(String plaintext, AccessTokenDto token) {
    }

    public Issued issue(String userId, List<String> scopes, Integer expiresInDays, String actor) {
        List<String> chosen = scopes == null || scopes.isEmpty() ? List.of("mcp") : scopes.stream()
                .map(s -> s == null ? "" : s.strip().toLowerCase(java.util.Locale.ROOT))
                .filter(SCOPES::contains).distinct().toList();
        if (chosen.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one scope: " + SCOPES);
        }
        Duration ttl = expiresInDays == null ? DEFAULT_TTL : Duration.ofDays(expiresInDays);
        if (ttl.isNegative() || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException("Expires in between 1 and " + MAX_TTL.toDays() + " days");
        }
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        String plaintext = "sa_" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Instant now = Instant.now();
        ApiToken token = new ApiToken(UUID.randomUUID().toString(), hash(plaintext), ApiToken.PERSONAL, userId, null,
                chosen, now, actor, now.plus(ttl), null, null);
        tokens.save(token);
        record(actor, "token.issue", token, "scopes=" + chosen);
        return new Issued(plaintext, dto(token));
    }

    public List<AccessTokenDto> list(String userId) {
        return tokens.listByUser(userId).stream().map(ApiTokenService::dto).toList();
    }

    /** Only the owner's tokens (the account page); an administrator sees the same list through the same check. */
    public void revoke(String id, String userId, String actor) {
        ApiToken token = tokens.find(id).orElseThrow(() -> new NotFoundException("Token not found: " + id));
        if (!token.userId().equals(userId)) {
            throw new ForbiddenException("只能吊销自己的令牌");
        }
        revokeNow(token, actor);
    }

    /** Resolves what a bearer credential stands for; an expired or revoked one resolves to empty. */
    public Optional<ApiToken> authenticate(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return Optional.empty();
        }
        return tokens.findByHash(hash(plaintext))
                .filter(t -> t.active(Instant.now()))
                .map(t -> {
                    tokens.touch(t.id(), Instant.now());
                    return t;
                });
    }

    /** A departure revokes everything the person held; nothing of theirs keeps a way in. */
    @EventListener
    public void onLeft(EmployeeLeft left) {
        TenantContext.run(left.companyId(), () -> {
            Instant now = Instant.now();
            tokens.listByUser(left.userId()).stream().filter(t -> t.revokedAt() == null)
                    .forEach(t -> revokeNow(t, AuditRecorder.SYSTEM));
        });
    }

    private void revokeNow(ApiToken token, String actor) {
        if (token.revokedAt() != null) {
            return;
        }
        tokens.save(token.revoked(Instant.now()));
        record(actor, "token.revoke", token, "type=" + token.type());
    }

    private void record(String actor, String action, ApiToken token, String detail) {
        if (audit != null && actor != null) {
            audit.record(actor, action, "api_token", token.id(), token.type(), detail);
        }
    }

    private static AccessTokenDto dto(ApiToken t) {
        return new AccessTokenDto(t.id(), t.type(), t.scopes(), t.createdAt(), t.expiresAt(), t.lastUsedAt(),
                t.revokedAt());
    }

    private static String hash(String plaintext) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(plaintext.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
