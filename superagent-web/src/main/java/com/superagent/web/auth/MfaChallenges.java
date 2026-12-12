package com.superagent.web.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * A sign-in that proved the password (or phone code, or identity provider) but not yet the second factor. It lives in
 * the same session for a few minutes; verifying it completes the session, and nothing else can use it.
 */
@Component
public class MfaChallenges {

    static final String KEY = "sa.mfa.pending";
    static final Duration TTL = Duration.ofMinutes(5);

    public static final String VERIFY = "verify";
    public static final String ENROLL = "enroll";

    public record Pending(String companyId, String userId, String loginName, String method, String mode,
                          Instant expiresAt) {
    }

    public void start(HttpSession session, String companyId, String userId, String loginName, String method,
                      String mode) {
        session.setAttribute(KEY,
                new Pending(companyId, userId, loginName, method, mode, Instant.now().plus(TTL)));
    }

    public Pending peek(HttpSession session) {
        if (session == null) {
            return null;
        }
        if (!(session.getAttribute(KEY) instanceof Pending pending)) {
            return null;
        }
        if (pending.expiresAt().isBefore(Instant.now())) {
            session.removeAttribute(KEY);
            return null;
        }
        return pending;
    }

    public void clear(HttpSession session) {
        if (session != null) {
            session.removeAttribute(KEY);
        }
    }
}
