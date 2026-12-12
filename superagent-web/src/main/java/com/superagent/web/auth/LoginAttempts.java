package com.superagent.web.auth;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Password sign-in protection: five failures within a quarter of an hour lock that account for a quarter of an hour.
 * In memory, like the sessions: one process, and a restart only makes people try again. The lock is keyed by the
 * company too, since usernames are only unique within one.
 */
@Component
class LoginAttempts {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration LOCK = Duration.ofMinutes(15);

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Map<String, Instant> lockedUntil = new ConcurrentHashMap<>();

    boolean locked(String company, String username) {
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
        String key = key(company, username);
        failures.remove(key);
        lockedUntil.remove(key);
    }

    private static String key(String company, String username) {
        return (company == null ? "" : company) + "\u0000" + (username == null ? "" : username);
    }
}
