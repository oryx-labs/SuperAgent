package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.DeliveryState;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationDelivery;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.notify.NotificationStore;
import com.superagent.core.tenant.Company;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.tenant.CompanyStore;
import com.superagent.core.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Sends what the service queued: pending deliveries, one channel at a time, with backoff between attempts. A
 * channel that fails three times in a row raises an alert for administrators and is left out of that alert, so a
 * broken channel cannot loop on its own failure. Work runs once per company, inside its tenant context.
 */
@Component
public class NotifyDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotifyDispatcher.class);
    private static final int MAX_PER_TICK = 20;
    /** Long enough for one send, short enough that a dead worker's rows are picked up again soon. */
    private static final int LEASE_SECONDS = 120;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> CONFIG = new TypeReference<>() { };

    private final NotifyService service;
    private final NotificationStore store;
    private final NotifyProperties props;
    private final CompanyStore companies;

    public NotifyDispatcher(NotifyService service, NotificationStore store, NotifyProperties props,
                            CompanyStore companies) {
        this.service = service;
        this.store = store;
        this.props = props;
        this.companies = companies;
    }

    @Scheduled(fixedDelayString = "${superagent.notify.poll-ms:5000}")
    public void tick() {
        if (!props.isEnabled()) {
            return;
        }
        for (Company company : companies.list()) {
            try {
                TenantContext.run(company.id(), this::drain);
            } catch (RuntimeException e) {
                log.warn("notification deliveries for company {} failed: {}", company.id(), e.getMessage(), e);
            }
        }
    }

    void drain() {
        drain(Instant.now());
    }

    void drain(Instant now) {
        for (NotificationDelivery delivery : store.dueDeliveries(now, MAX_PER_TICK)) {
            if (delivery.groupKey() != null && !delivery.groupKey().isBlank()) {
                try {
                    deliverGroup(delivery.groupKey(), now);
                } catch (RuntimeException e) {
                    log.warn("notification digest {} failed: {}", delivery.groupKey(), e.getMessage(), e);
                }
                continue;
            }
            Instant lease = now.plusSeconds(LEASE_SECONDS);
            if (!store.claim(delivery.id(), now, lease)) {
                continue; // another instance took it, or it is no longer due
            }
            try {
                deliver(delivery, now);
            } catch (RuntimeException e) {
                log.warn("notification delivery {} failed: {}", delivery.id(), e.getMessage(), e);
            }
        }
    }

    /** Everything already due in one channel's window goes out as one message. */
    private void deliverGroup(String groupKey, Instant now) {
        List<NotificationDelivery> waiting = store.deliveriesInGroup(groupKey, now);
        if (waiting.isEmpty()) {
            return;
        }
        Instant lease = now.plusSeconds(LEASE_SECONDS);
        List<NotificationDelivery> claimed = new ArrayList<>();
        for (NotificationDelivery candidate : waiting) {
            if (store.claim(candidate.id(), now, lease)) {
                claimed.add(candidate); // a row another instance already took is skipped
            }
        }
        if (claimed.isEmpty()) {
            return;
        }
        NotificationDelivery first = claimed.get(0);
        ChannelInstance channel = store.channel(first.channelId()).orElse(null);
        if (channel == null) {
            claimed.forEach(d -> store.saveDelivery(d.failed("渠道已被删除", now.plusSeconds(86_400))));
            return;
        }
        NotifyChannel adapter = service.adapters().get(channel.type());
        if (adapter == null) {
            claimed.forEach(d -> store.saveDelivery(d.failed("这个渠道类型还不能发送", now.plusSeconds(86_400))));
            return;
        }
        Map<String, Notification> distinct = new LinkedHashMap<>();
        for (NotificationDelivery delivery : claimed) {
            store.findNotification(delivery.notificationId()).ifPresent(n -> distinct.putIfAbsent(n.id(), n));
        }
        if (distinct.isEmpty()) {
            claimed.forEach(d -> store.saveDelivery(d.failed("通知已被清理", now.plusSeconds(86_400))));
            return;
        }
        String config = service.secrets().decrypt(channel.configCipher());
        int perMinute = limit(config);
        if (perMinute > 0 && store.sentSince(channel.id(), now.minusSeconds(60)) >= perMinute) {
            claimed.forEach(d -> store.saveDelivery(d.retrying("渠道每分钟最多 " + perMinute + " 条，已暂缓",
                    now.plusSeconds(60))));
            return;
        }
        try {
            adapter.send(channel, digest(distinct.values().stream().toList(), now), config, first.target(),
                    new DeliveryContext(TenantContext.require(),
                            claimed.stream().map(NotificationDelivery::id).toList()));
            claimed.forEach(d -> store.saveDelivery(d.sent(now)));
            store.saveChannel(channel.withSuccess(now));
            if (channel.unhealthy()) {
                service.resolve(channelFingerprint(channel), "渠道「" + channel.name() + "」已恢复，通知可以正常发出。");
            }
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            for (NotificationDelivery delivery : claimed) {
                int attempts = delivery.attempts() + 1;
                if (attempts >= props.getMaxAttempts()) {
                    store.saveDelivery(delivery.failed(message, now.plusSeconds(86_400)));
                } else {
                    store.saveDelivery(delivery.retrying(message, now.plusSeconds(backoffSeconds(attempts))));
                }
            }
            ChannelInstance failed = channel.withFailure(message, 3);
            store.saveChannel(failed);
            if (failed.unhealthy() && !channel.unhealthy()) {
                service.publish(NotificationMessage.alert("notify", NotificationSeverity.MAJOR,
                                "通知渠道「" + channel.name() + "」连续 " + failed.consecutiveFailures() + " 次发送失败",
                                "原因：" + message + "。到「告警与通知 → 渠道」检查配置；其它渠道不受影响。",
                                channelFingerprint(channel))
                        .withLabel("exclude_channel", channel.id()));
            }
        }
    }

    /** One message standing for the window: a headline, then one line per notification. */
    private static Notification digest(List<Notification> notifications, Instant now) {
        NotificationSeverity severity = notifications.stream().map(Notification::severity)
                .max(Comparator.comparingInt(NotificationSeverity::rank)).orElse(NotificationSeverity.INFO);
        String body = notifications.stream()
                .map(n -> "• " + (n.status() == NotificationStatus.RESOLVED ? "已恢复：" : "") + n.title()
                        + (n.count() > 1 ? "（×" + n.count() + "）" : ""))
                .collect(Collectors.joining("\n"));
        if (body.length() > 4000) {
            body = body.substring(0, 4000) + "…";
        }
        return new Notification("digest:" + UUID.randomUUID(), NotificationKind.NOTICE, "digest", severity,
                "共 " + notifications.size() + " 条通知", body, null, Map.of(), null, NotificationStatus.FIRING,
                null, false, notifications.size(), now, now, null);
    }

    private void deliver(NotificationDelivery delivery, Instant now) {
        Notification notification = store.findNotification(delivery.notificationId()).orElse(null);
        ChannelInstance channel = store.channel(delivery.channelId()).orElse(null);
        if (notification == null || channel == null) {
            store.saveDelivery(delivery.failed("渠道或通知已被删除", now.plusSeconds(86_400)));
            return;
        }
        NotifyChannel adapter = service.adapters().get(channel.type());
        if (adapter == null) {
            store.saveDelivery(delivery.failed("这个渠道类型还不能发送", now.plusSeconds(86_400)));
            return;
        }
        String config = service.secrets().decrypt(channel.configCipher());
        int perMinute = limit(config);
        if (perMinute > 0 && store.sentSince(channel.id(), now.minusSeconds(60)) >= perMinute) {
            // Held back rather than dropped: it goes out when the window has room again.
            store.saveDelivery(delivery.retrying("渠道每分钟最多 " + perMinute + " 条，已暂缓", now.plusSeconds(60)));
            return;
        }
        try {
            adapter.send(channel, notification, config, delivery.target(),
                    new DeliveryContext(TenantContext.require(), List.of(delivery.id())));
            store.saveDelivery(delivery.sent(now));
            store.saveChannel(channel.withSuccess(now));
            if (channel.unhealthy()) {
                service.resolve(channelFingerprint(channel),
                        "渠道「" + channel.name() + "」已恢复，通知可以正常发出。");
            }
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            int attempts = delivery.attempts() + 1;
            if (attempts >= props.getMaxAttempts()) {
                store.saveDelivery(delivery.failed(message, now.plusSeconds(86_400)));
            } else {
                store.saveDelivery(delivery.retrying(message, now.plusSeconds(backoffSeconds(attempts))));
            }
            ChannelInstance failed = channel.withFailure(message, 3);
            store.saveChannel(failed);
            if (failed.unhealthy() && !channel.unhealthy()) {
                service.publish(NotificationMessage.alert("notify", NotificationSeverity.MAJOR,
                                "通知渠道「" + channel.name() + "」连续 " + failed.consecutiveFailures() + " 次发送失败",
                                "原因：" + message + "。到「告警与通知 → 渠道」检查配置；其它渠道不受影响。",
                                channelFingerprint(channel))
                        .withLabel("exclude_channel", channel.id()));
            }
            if (delivery.state() == DeliveryState.HELD) {
                log.debug("held delivery {} failed; next attempt scheduled", delivery.id());
            }
        }
    }

    private static int limit(String config) {
        if (config == null || config.isBlank()) {
            return 0;
        }
        try {
            String value = JSON.readValue(config, CONFIG).get("rateLimitPerMinute");
            return value == null || value.isBlank() ? 0 : Math.max(0, Integer.parseInt(value.strip()));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String channelFingerprint(ChannelInstance channel) {
        return "channel:" + channel.id() + ":down";
    }

    /** 30 seconds, then doubling, at most an hour between attempts. */
    private static long backoffSeconds(int attempts) {
        return Math.min(3_600, 30L * (1L << Math.min(7, Math.max(0, attempts - 1))));
    }

    @Override
    public String toString() {
        return "NotifyDispatcher(" + Objects.toString(props.getPollMs()) + "ms)";
    }
}
