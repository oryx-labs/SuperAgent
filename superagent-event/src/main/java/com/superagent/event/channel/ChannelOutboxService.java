package com.superagent.event.channel;

import com.superagent.core.channel.ChannelOutboxMessage;
import com.superagent.core.channel.ChannelOutboxStore;
import com.superagent.core.channel.ChannelSendException;
import com.superagent.core.channel.ChannelSender;
import com.superagent.core.channel.ChannelSendOrigin;
import com.superagent.platform.tenant.CompanyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * The outgoing queue: every channel message is written first and sent from here, so a slow or down channel never
 * blocks the caller and a failed send is retried with backoff. A proactive send needs approval before it is queued.
 */
@Service
public class ChannelOutboxService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ChannelOutboxService.class);
    static final int BATCH = 50;
    static final int MAX_ATTEMPTS = 8;

    private final ChannelOutboxStore store;
    private final Map<String, ChannelSender> senders;
    private final CompanyService companies;
    private ChannelHealthService health; // null in tests
    private EmployeeIdentityService employeeIdentities; // null in tests
    /** Rows the outbox settles when a queued notification lands or fails; null in tests. */
    private com.superagent.core.notify.NotificationLogStore notificationLog;
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "channel-outbox");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean running;
    /** Per-channel sliding window: at most this many sends a minute; 0 turns the pacing off. */
    private int perMinute = 20;
    private final Map<String, Deque<Instant>> sentAt = new ConcurrentHashMap<>();

    public ChannelOutboxService(ChannelOutboxStore store, Collection<ChannelSender> senders, CompanyService companies) {
        this.store = store;
        this.senders = senders.stream().collect(Collectors.toUnmodifiableMap(ChannelSender::type, s -> s));
        this.companies = companies;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setHealth(ChannelHealthService health) {
        this.health = health;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEmployeeIdentities(EmployeeIdentityService employeeIdentities) {
        this.employeeIdentities = employeeIdentities;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNotificationLog(com.superagent.core.notify.NotificationLogStore notificationLog) {
        this.notificationLog = notificationLog;
    }

    @org.springframework.beans.factory.annotation.Value("${superagent.channel.outbox.per-minute:20}")
    void setPerMinute(int perMinute) {
        this.perMinute = Math.max(0, perMinute);
    }

    /** Queues one message; a proactive send without approval is refused here, before it is stored. */
    public ChannelOutboxMessage enqueue(String owner, String channel, String body, ChannelSendOrigin origin,
                                        boolean approved, String idempotencyKey) {
        return enqueue(owner, channel, body, origin, approved, idempotencyKey, ChannelOutboxMessage.TEXT);
    }

    /** {@code format}: text or markdown; a channel without markdown sends it as text. */
    public ChannelOutboxMessage enqueue(String owner, String channel, String body, ChannelSendOrigin origin,
                                        boolean approved, String idempotencyKey, String format) {
        return enqueue(owner, channel, body, origin, approved, idempotencyKey, format, ChannelOutboxMessage.BOT);
    }

    /** {@code senderIdentity}: bot or employee; an employee send needs that person's stored token. */
    public ChannelOutboxMessage enqueue(String owner, String channel, String body, ChannelSendOrigin origin,
                                        boolean approved, String idempotencyKey, String format, String senderIdentity) {
        return enqueue(owner, channel, body, origin, approved, idempotencyKey, format, senderIdentity, null);
    }

    /**
     * The full form: {@code attachments} are Files ids. An unapproved proactive message is stored as a proposal for
     * someone to approve; everything else goes out on the next tick.
     */
    public ChannelOutboxMessage enqueue(String owner, String channel, String body, ChannelSendOrigin origin,
                                        boolean approved, String idempotencyKey, String format, String senderIdentity,
                                        String attachments) {
        if (ChannelOutboxMessage.EMPLOYEE.equals(senderIdentity)
                && (employeeIdentities == null || employeeIdentities.token(owner, channel).isEmpty())) {
            throw new com.superagent.core.error.ForbiddenException(
                    "这个员工还没有授权" + com.superagent.core.inbox.EventSource.label(channel) + "的员工身份发送");
        }
        ChannelOutboxMessage message = ChannelOutboxMessage.pending(owner, channel, body, origin, approved,
                idempotencyKey, format, senderIdentity, attachments);
        store.enqueue(message);
        return message;
    }

    /** Proactive messages waiting for approval. */
    public List<ChannelOutboxMessage> proposed(int limit) {
        return store.proposed(limit);
    }

    /** Approves a proposal: the next tick sends it. */
    public ChannelOutboxMessage approve(String id) {
        ChannelOutboxMessage message = store.find(id)
                .orElseThrow(() -> new com.superagent.core.error.NotFoundException("没有这条待确认消息"));
        if (!ChannelOutboxMessage.PROPOSED.equals(message.status())) {
            throw new com.superagent.core.error.ConflictException("这条消息已经处理过了");
        }
        ChannelOutboxMessage approved = message.approve();
        store.save(approved);
        return approved;
    }

    /** Turns a proposal down; it stays as a record and is never sent. */
    public ChannelOutboxMessage reject(String id, String why) {
        ChannelOutboxMessage message = store.find(id)
                .orElseThrow(() -> new com.superagent.core.error.NotFoundException("没有这条待确认消息"));
        if (!ChannelOutboxMessage.PROPOSED.equals(message.status())) {
            throw new com.superagent.core.error.ConflictException("这条消息已经处理过了");
        }
        ChannelOutboxMessage rejected = message.rejected(why);
        store.save(rejected);
        return rejected;
    }

    void tick(Instant now) {
        for (ChannelOutboxMessage message : store.claimDue(now, BATCH)) {
            ChannelSender sender = senders.get(message.channel());
            if (sender == null) {
                store.save(message.failed("没有这个渠道的发送实现"));
                continue;
            }
            Instant allowed = allowedAt(message.channel(), now);
            if (allowed.isAfter(now)) {
                store.save(message.deferred(allowed)); // the channel's quota is spent: try next window
                continue;
            }
            try {
                sender.send(message);
                store.save(message.sent(null));
                settle(message, true, null);
                recordSend(message.channel());
                if (health != null) {
                    health.sent(message.channel());
                }
            } catch (ChannelSendException e) {
                boolean retry = e.retryable() && message.attempts() + 1 < MAX_ATTEMPTS;
                store.save(retry
                        ? message.retryAfter(now.plus(backoff(message.attempts() + 1)), e.getMessage())
                        : message.failed(e.getMessage()));
                if (!retry) {
                    settle(message, false, e.getMessage());
                }
                if (health != null) {
                    health.failed(message.channel());
                }
            } catch (RuntimeException e) {
                boolean retry = message.attempts() + 1 < MAX_ATTEMPTS;
                store.save(retry
                        ? message.retryAfter(now.plus(backoff(message.attempts() + 1)), e.getMessage())
                        : message.failed(e.getMessage()));
                if (!retry) {
                    settle(message, false, e.getMessage());
                }
                if (health != null) {
                    health.failed(message.channel());
                }
            }
        }
    }

    /**
     * A queued notification carries its log id as {@code notif:<id>}: once the queue knows how the send went, the
     * log row is settled, so the page shows delivered / failed rather than staying at pending forever.
     */
    private void settle(ChannelOutboxMessage message, boolean sent, String why) {
        String key = message.idempotencyKey();
        if (notificationLog == null || key == null || !key.startsWith("notif:")) {
            return;
        }
        String id = key.substring("notif:".length());
        try {
            notificationLog.find(id).ifPresent(row -> notificationLog.save(sent ? row.sent() : row.failed(why)));
        } catch (RuntimeException e) {
            log.warn("could not settle notification {}: {}", id, e.getMessage());
        }
    }

    static Duration backoff(int attempt) {
        return switch (attempt) {
            case 1 -> Duration.ofSeconds(30);
            case 2 -> Duration.ofMinutes(2);
            case 3 -> Duration.ofMinutes(10);
            default -> Duration.ofHours(1);
        };
    }

    /** When this channel may send again: now, or the moment its oldest send leaves the one-minute window. */
    private Instant allowedAt(String channel, Instant now) {
        if (perMinute <= 0) {
            return now;
        }
        Deque<Instant> times = sentAt.computeIfAbsent(channel, k -> new ConcurrentLinkedDeque<>());
        synchronized (times) {
            Instant cutoff = now.minus(Duration.ofMinutes(1));
            while (!times.isEmpty() && times.peekFirst().isBefore(cutoff)) {
                times.removeFirst();
            }
            return times.size() < perMinute ? now : times.peekFirst().plus(Duration.ofMinutes(1));
        }
    }

    private void recordSend(String channel) {
        if (perMinute <= 0) {
            return;
        }
        Deque<Instant> times = sentAt.computeIfAbsent(channel, k -> new ConcurrentLinkedDeque<>());
        synchronized (times) {
            times.addLast(Instant.now());
        }
    }

    @Override
    public void start() {
        running = true;
        ticker.scheduleWithFixedDelay(() -> companies.forEach(() -> {
            try {
                tick(Instant.now());
            } catch (RuntimeException e) {
                log.warn("channel outbox tick failed: {}", e.getMessage());
            }
        }), 15, 15, TimeUnit.SECONDS);
    }

    @Override
    public void stop() {
        running = false;
        ticker.shutdownNow();
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
