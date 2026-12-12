package com.superagent.event.channel;

import com.superagent.core.channel.ChannelBindAttemptStore;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Who a channel account belongs to: the bind code, the link table ({@code event_source}), and the lookups the
 * connectors share. A platform account belongs to one employee — binding it moves it from whoever had it before.
 */
@Service
public class ChannelIdentityService {

    static final Pattern BIND = Pattern.compile("^\\s*(?:绑定|bind)\\s*([A-Za-z0-9]{4,16})\\s*$", Pattern.CASE_INSENSITIVE);
    static final int MAX_BIND_FAILURES = 5;
    static final String DIGEST_TIME = "09:00";
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    public enum Bind { NOT_A_BIND, LINKED, BAD_CODE, LOCKED }

    /** {@code owner} is set only when the binding succeeded. */
    public record BindResult(Bind outcome, String owner) {
        static BindResult of(Bind outcome) {
            return new BindResult(outcome, null);
        }
    }

    private final EventSourceStore links;
    private final Map<String, Integer> localFailures = new ConcurrentHashMap<>();
    private final Map<String, Instant> hinted = new ConcurrentHashMap<>();
    /** Wrong-guess counts that survive a restart; null in tests, where the in-memory map is enough. */
    private ChannelBindAttemptStore attempts;

    public ChannelIdentityService(EventSourceStore links) {
        this.links = links;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAttempts(ChannelBindAttemptStore attempts) {
        this.attempts = attempts;
    }

    /**
     * A "绑定 code" message from someone the channel doesn't know (or who wants to rebind). {@code companyKey}
     * keeps wrong guesses counted per company.
     */
    public BindResult bind(String type, String companyKey, String appId, String externalId, String text) {
        Matcher m = BIND.matcher(text == null ? "" : text);
        if (!m.matches()) {
            return BindResult.of(Bind.NOT_A_BIND);
        }
        if (failures(type, companyKey, externalId) >= MAX_BIND_FAILURES) {
            return BindResult.of(Bind.LOCKED);
        }
        Optional<EventSource> match = links.list().stream()
                .filter(s -> type.equals(s.type()) && m.group(1).equalsIgnoreCase(s.bindCode()))
                .findFirst();
        if (match.isEmpty()) {
            recordFailure(type, companyKey, externalId);
            return BindResult.of(Bind.BAD_CODE);
        }
        clearFailures(type, companyKey, externalId);
        link(type, appId, match.get().owner(), externalId, true);
        return new BindResult(Bind.LINKED, match.get().owner());
    }

    private int failures(String type, String companyKey, String externalId) {
        return attempts != null ? attempts.failures(type, externalId)
                : localFailures.getOrDefault(companyKey + "/" + externalId, 0);
    }

    private void recordFailure(String type, String companyKey, String externalId) {
        if (attempts != null) {
            attempts.increment(type, externalId);
        } else {
            localFailures.merge(companyKey + "/" + externalId, 1, Integer::sum);
        }
    }

    private void clearFailures(String type, String companyKey, String externalId) {
        if (attempts != null) {
            attempts.clear(type, externalId);
        } else {
            localFailures.remove(companyKey + "/" + externalId);
        }
    }

    /**
     * Drops links under this app for employees who are no longer active (disabled, deleted). Returns how many links
     * were cleared; a disabled employee's history stays, but nothing new is routed to them.
     */
    public int prune(String type, String appId, java.util.Set<String> activeOwners) {
        int cleared = 0;
        for (EventSource s : links.list()) {
            if (type.equals(s.type()) && s.linkedTo(appId) && !activeOwners.contains(s.owner())) {
                links.save(s.withBinding(s.appId(), null));
                cleared++;
            }
        }
        return cleared;
    }

    /**
     * Records {@code externalId} as {@code owner}'s account under {@code appId}. With {@code replace} false an
     * existing link under the same app is kept: phone matching must not undo a bind code. Returns whether the
     * stored link changed.
     */
    public boolean link(String type, String appId, String owner, String externalId, boolean replace) {
        EventSource cur = links.find(owner, type).orElse(null);
        if (cur != null && cur.linkedTo(appId) && (!replace || externalId.equals(cur.ownerExternalId()))) {
            return false;
        }
        // One account, one employee: whoever had it under this app loses it.
        links.list().stream().filter(s -> type.equals(s.type()) && !s.owner().equals(owner)
                        && s.linkedTo(appId) && externalId.equals(s.ownerExternalId()))
                .forEach(s -> links.save(s.withBinding(s.appId(), null)));
        links.save(cur == null
                ? EventSource.create(owner, type, appId, externalId, null, DIGEST_TIME, ZONE.getId(), LocalDate.now(ZONE))
                : cur.withBinding(appId, externalId));
        return true;
    }

    /** external account id → platform user, for everyone linked under this app. */
    public Map<String, String> owners(String type, String appId) {
        Map<String, String> out = new HashMap<>();
        links.listEnabled(type).stream().filter(s -> s.linkedTo(appId))
                .forEach(s -> out.put(s.ownerExternalId(), s.owner()));
        return out;
    }

    public Optional<String> ownerOf(String type, String appId, String externalId) {
        if (externalId == null) {
            return Optional.empty();
        }
        return links.listEnabled(type).stream()
                .filter(s -> s.linkedTo(appId) && externalId.equals(s.ownerExternalId()))
                .map(EventSource::owner).findFirst();
    }

    /** True at most once per {@code every}: the "you're not linked" hint must not answer every message. */
    public boolean hintAllowed(String key, Duration every) {
        Instant last = hinted.get(key);
        if (last != null && Instant.now().isBefore(last.plus(every))) {
            return false;
        }
        hinted.put(key, Instant.now());
        return true;
    }
}
