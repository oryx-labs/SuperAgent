package com.superagent.platform.apitoken;

import com.superagent.core.apitoken.ApiToken;
import com.superagent.core.apitoken.ApiTokenStore;
import com.superagent.core.audit.AuditRecorder;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Open API tokens: long-lived credentials an external caller presents instead of a session cookie, acting as the
 * user they are bound to. Only the SHA-256 hash is stored, so the plaintext is shown once, when it is issued.
 * Revoking a token or disabling / removing its user ends it at once.
 */
@Service("openApiTokenService")
public class ApiTokenService {

    public static final String PREFIX = "sa_at_";
    private static final int PREFIX_LENGTH = PREFIX.length() + 8;
    private static final int MAX_NAME = 128;
    private static final HexFormat HEX = HexFormat.of();

    private final ApiTokenStore tokens;
    private final UserStore users;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private AuditRecorder audit; // null in tests: nothing to record

    public ApiTokenService(ApiTokenStore tokens, UserStore users, Clock clock) {
        this.tokens = tokens;
        this.users = users;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setAudit(AuditRecorder audit) {
        this.audit = audit;
    }

    /** A newly issued token: the plaintext is returned exactly once; only its hash is kept. */
    public record Issued(String plaintext, ApiToken token) {
    }

    /** A token that passed authentication, with the user it is bound to. */
    public record Authenticated(ApiToken token, User user) {
    }

    /** The current company's tokens, newest first. */
    public List<ApiToken> list() {
        return tokens.listByCompany(TenantContext.require());
    }

    /** Issues a token for one user of the current company, expiring at {@code expiresAt} (null: never). */
    public Issued issue(String name, String userId, Instant expiresAt, String actor) {
        String company = TenantContext.require();
        String label = name == null ? "" : name.strip();
        if (label.isEmpty()) {
            throw new IllegalArgumentException("Token name is required");
        }
        if (label.length() > MAX_NAME) {
            throw new IllegalArgumentException("Token name is too long (max " + MAX_NAME + ")");
        }
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("A user to bind the token to is required");
        }
        User user = users.findById(userId)
                .filter(u -> u.enabled() && u.leftAt() == null)
                .orElseThrow(() -> new IllegalArgumentException("No such enabled user: " + userId));
        Instant now = clock.instant();
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new IllegalArgumentException("Expiry must be in the future");
        }
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String plaintext = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        String prefix = plaintext.substring(0, Math.min(PREFIX_LENGTH, plaintext.length()));
        ApiToken token = new ApiToken(UUID.randomUUID().toString(), company, label, hash(plaintext), prefix,
                user.id(), actor, now, expiresAt, null, null);
        tokens.create(token);
        record(actor, "api_token.create", token, "user=" + user.id());
        return new Issued(plaintext, token);
    }

    /** Revokes one of the current company's tokens. Idempotent; another company's token is not found. */
    public ApiToken revoke(String id, String actor) {
        String company = TenantContext.require();
        ApiToken token = tokens.findById(id)
                .filter(t -> company.equals(t.companyId()))
                .orElseThrow(() -> new NotFoundException("No such token: " + id));
        if (token.revoked()) {
            return token;
        }
        ApiToken revoked = token.revoked(clock.instant());
        tokens.update(revoked);
        record(actor, "api_token.revoke", revoked, "user=" + revoked.userId());
        return revoked;
    }

    /**
     * Resolves a presented token to the token and the enabled user it is bound to; unknown, expired, revoked and
     * disabled / departed users all resolve to empty. A hit records the use time.
     */
    public Optional<Authenticated> authenticate(String plaintext) {
        if (plaintext == null || !plaintext.startsWith(PREFIX)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return tokens.findByHash(hash(plaintext))
                .filter(t -> t.active(now))
                .flatMap(t -> TenantContext.call(t.companyId(), () -> users.findById(t.userId()))
                        .filter(u -> u.enabled() && u.leftAt() == null)
                        .map(u -> {
                            ApiToken used = t.usedAt(now);
                            tokens.update(used);
                            return new Authenticated(used, u);
                        }));
    }

    /** {@code active}, {@code expired} or {@code revoked}, judged at the service's clock. */
    public String status(ApiToken token) {
        return token.status(clock.instant()).name().toLowerCase(Locale.ROOT);
    }

    static String hash(String plaintext) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(digest.digest(plaintext.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void record(String actor, String action, ApiToken token, String detail) {
        if (audit != null && actor != null) {
            audit.record(actor, action, "api_token", token.id(), token.name(), detail);
        }
    }
}
