package com.superagent.web.auth;

import com.superagent.core.auth.AuthAttemptStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Second-factor attempts, counted server-side per person rather than per session: five wrong codes in ten minutes lock
 * the second factor for ten minutes, and only a successful code clears the count. Starting a new sign-in (a new
 * session, after the password or phone code) does not reset it, so an attacker who knows the password cannot keep
 * trying six-digit codes by reconnecting. Kept in the database when one is wired ({@link AuthAttemptStore}), so every
 * router counts and locks the same; in memory otherwise (tests).
 */
@Component
public class MfaAttempts {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(10);
    static final Duration LOCK = Duration.ofMinutes(10);

    static final String KIND = "mfa";

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Map<String, Instant> lockedUntil = new ConcurrentHashMap<>();
    private AuthAttemptStore store; // null: in memory (tests)

    @Autowired(required = false)
    void setStore(AuthAttemptStore store) {
        this.store = store;
    }

    public boolean locked(String companyId, String userId) {
        if (store != null && companyId != null && !companyId.isBlank()) {
            Instant now = Instant.now();
            AuthAttemptStore.Attempt a = store.find(companyId, KIND, userId).orElse(AuthAttemptStore.Attempt.NONE);
            if (a.lockedUntil() != null) {
                if (a.lockedUntil().isAfter(now)) {
                    return true;
                }
                store.clear(companyId, KIND, userId);
            }
            return false;
        }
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
        if (store != null && companyId != null && !companyId.isBlank()) {
            store.update(companyId, KIND, userId, current -> {
                Instant now = Instant.now();
                if (current.lockedUntil() != null && current.lockedUntil().isAfter(now)) {
                    return current;
                }
                List<Instant> recent = new ArrayList<>(current.failures().stream()
                        .filter(t -> !t.isBefore(now.minus(WINDOW))).toList());
                recent.add(now);
                if (recent.size() >= MAX_FAILURES) {
                    return new AuthAttemptStore.Attempt(List.of(), now.plus(LOCK));
                }
                return new AuthAttemptStore.Attempt(List.copyOf(recent), null);
            });
            return;
        }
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
        if (store != null && companyId != null && !companyId.isBlank()) {
            store.clear(companyId, KIND, userId);
            return;
        }
        String key = key(companyId, userId);
        failures.remove(key);
        lockedUntil.remove(key);
    }

    private static String key(String companyId, String userId) {
        return (companyId == null ? "" : companyId) + "\u0000" + (userId == null ? "" : userId);
    }
}
