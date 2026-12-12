package com.superagent.web.auth;

import org.springframework.context.event.EventListener;
import org.springframework.security.web.session.HttpSessionDestroyedEvent;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** What each live session is: who signed in, from what device, and when. Cleaned up when the session goes. */
@Component
class SessionDirectory {

    record Device(String sessionId, String userId, String companyId, String device, String ip, Instant loginAt) {
    }

    private final Map<String, Device> devices = new ConcurrentHashMap<>();

    void record(String sessionId, String userId, String companyId, String device, String ip) {
        devices.put(sessionId, new Device(sessionId, userId, companyId, device, ip, Instant.now()));
    }

    List<Device> of(String userId) {
        return devices.values().stream().filter(d -> d.userId().equals(userId)).toList();
    }

    Optional<Device> find(String sessionId) {
        return Optional.ofNullable(devices.get(sessionId));
    }

    void remove(String sessionId) {
        devices.remove(sessionId);
    }

    @EventListener
    void destroyed(HttpSessionDestroyedEvent event) {
        try {
            remove(event.getSession().getId());
        } catch (IllegalStateException alreadyInvalid) {
            // nothing left to forget
        }
    }

    /** A short device label from the User-Agent: enough to recognise the browser. */
    static String deviceOf(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "unknown";
        }
        String ua = userAgent.length() > 160 ? userAgent.substring(0, 160) : userAgent;
        String os = ua.contains("Windows") ? "Windows" : ua.contains("Mac OS X") ? "macOS"
                : ua.contains("Android") ? "Android" : ua.contains("iPhone") || ua.contains("iPad") ? "iOS"
                : ua.contains("Linux") ? "Linux" : "";
        String browser = ua.contains("Edg/") ? "Edge" : ua.contains("Chrome/") ? "Chrome"
                : ua.contains("Firefox/") ? "Firefox" : ua.contains("Safari/") ? "Safari" : "";
        String label = (browser + " " + os).trim();
        return label.isEmpty() ? ua : label;
    }
}
