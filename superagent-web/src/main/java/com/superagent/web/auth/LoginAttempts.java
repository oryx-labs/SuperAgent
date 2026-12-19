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
 * Password sign-in protection: five failures within a quarter of an hour lock that account for a quarter of an hour.
 * Kept in the database when one is wired ({@link AuthAttemptStore}), so every router counts and locks the same; in
 * memory otherwise (tests). The lock is keyed by the company too, since usernames are only unique within one.
 */
@Component
class LoginAttempts {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration LOCK = Duration.ofMinutes(15);

    static final String KIND = "password";

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Map<String, Instant> lockedUntil = new ConcurrentHashMap<>();
    private AuthAttemptStore store; // null: in memory (tests)

    @Autowired(required = false)
    void setStore(AuthAttemptStore store) {
        this.store = store;
    }

    boolean locked(String company, String username) {
        if (store != null && company != null && !company.isBlank()) {
            Instant now = Instant.now();
            AuthAttemptStore.Attempt a = store.find(company, KIND, username).orElse(AuthAttemptStore.Attempt.NONE);
            if (a.lockedUntil() != null) {
                if (a.lockedUntil().isAfter(now)) {
                    return true;
                }
                store.clear(company, KIND, username); // the lock ran out: start afresh
            }
            return false;
        }
        String key = key(company, username);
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

    void failed(String company, String username) {
        if (store != null && company != null && !company.isBlank()) {
            store.update(company, KIND, username, current -> {
                Instant now = Instant.now();
                if (current.lockedUntil() != null && current.lockedUntil().isAfter(now)) {
                    return current; // already locked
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
        String key = key(company, username);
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

    void succeeded(String company, String username) {
        if (store != null && company != null && !company.isBlank()) {
            store.clear(company, KIND, username);
            return;
        }
        String key = key(company, username);
        failures.remove(key);
        lockedUntil.remove(key);
    }

    private static String key(String company, String username) {
        return (company == null ? "" : company) + "\u0000" + (username == null ? "" : username);
    }
}
