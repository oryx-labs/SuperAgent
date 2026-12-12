package com.superagent.web.auth;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Second-factor attempts, counted server-side per person rather than per session: five wrong codes in ten minutes lock
 * the second factor for ten minutes, and only a successful code clears the count. Starting a new sign-in (a new
 * session, after the password or phone code) does not reset it, so an attacker who knows the password cannot keep
 * trying six-digit codes by reconnecting. In memory, like the sessions.
 */
@Component
public class MfaAttempts {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(10);
    static final Duration LOCK = Duration.ofMinutes(10);

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Map<String, Instant> lockedUntil = new ConcurrentHashMap<>();

    public boolean locked(String companyId, String userId) {
        String key = key(companyId, userId);
        Instant until = lockedUntil.get(key);
        if (until == null) {
            return false;
        }
        if (until.isAfter(Instant.now())) {
            return true;
        }
        lockedUntil.remove(key);
        failures.remove(key);
        return false;
    }

    public void failed(String companyId, String userId) {
        String key = key(companyId, userId);
        Instant now = Instant.now();
        Deque<Instant> recent = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (recent) {
            recent.addLast(now);
            while (!recent.isEmpty() && recent.peekFirst().isBefore(now.minus(WINDOW))) {
                recent.removeFirst();
            }
            if (recent.size() >= MAX_FAILURES) {
                lockedUntil.put(key, now.plus(LOCK));
                recent.clear();
            }
        }
    }

    public void succeeded(String companyId, String userId) {
        String key = key(companyId, userId);
        failures.remove(key);
        lockedUntil.remove(key);
    }

    private static String key(String companyId, String userId) {
        return (companyId == null ? "" : companyId) + "\u0000" + (userId == null ? "" : userId);
    }
}
