package com.superagent.storage.jdbc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.DeliveryState;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotificationDelivery;
import com.superagent.core.notify.NotificationDetector;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationRoute;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.notify.NotificationSilence;
import com.superagent.core.notify.NotificationStatus;
import com.superagent.core.notify.NotificationStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** JDBC {@link NotificationStore}; backends differ only in the DDL they run first. */
abstract class AbstractJdbcNotifyStore implements NotificationStore {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() { };
    private static final TypeReference<List<String>> IDS = new TypeReference<>() { };

    protected final JdbcTemplate jdbc;

    protected AbstractJdbcNotifyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates one table (and drops a legacy one without company_id), the same way every store does. */
    protected final void create(String ddl) {
        TenantSchema.create(jdbc, ddl);
    }

    // --- notifications ---

    private static final String NOTIFICATION_COLUMNS = "(company_id, id, kind, source, severity, title, body, link, "
            + "labels, fingerprint, status, recipient, inapp, alert_count, first_at, last_at, resolved_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public void saveNotification(Notification n) {
        jdbc.update("REPLACE INTO notification " + NOTIFICATION_COLUMNS, TenantSchema.company(), n.id(), n.kind().name(),
                nn(n.source()), n.severity().name(), nn(n.title()), nn(n.body()), nn(n.link()), json(n.labels()),
                n.fingerprint(), n.status().name(), n.recipient(), n.inapp(), n.count(), utc(n.firstAt()),
                utc(n.lastAt()), utc(n.resolvedAt()));
    }

    private final RowMapper<Notification> notificationMapper = (rs, i) -> new Notification(rs.getString("id"),
            NotificationKind.valueOf(rs.getString("kind")), rs.getString("source"),
            NotificationSeverity.of(rs.getString("severity")), rs.getString("title"), empty(rs.getString("body")),
            empty(rs.getString("link")), labels(rs.getString("labels")), empty(rs.getString("fingerprint")),
            NotificationStatus.valueOf(rs.getString("status")), empty(rs.getString("recipient")),
            rs.getBoolean("inapp"), rs.getInt("alert_count"), instant(rs, "first_at"), instant(rs, "last_at"),
            instant(rs, "resolved_at"));

    @Override
    public Optional<Notification> findNotification(String id) {
        return jdbc.query("SELECT * FROM notification WHERE company_id = ? AND id = ?", notificationMapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<Notification> findFiring(String fingerprint) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return Optional.empty();
        }
        return jdbc.query("SELECT * FROM notification WHERE company_id = ? AND fingerprint = ? AND status = 'FIRING' "
                        + "ORDER BY last_at DESC LIMIT 1", notificationMapper, TenantSchema.company(), fingerprint)
                .stream().findFirst();
    }

    @Override
    public List<Notification> listNotifications(NotificationKind kind, NotificationSeverity severity, String source,
                                                NotificationStatus status, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM notification WHERE company_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(TenantSchema.company());
        if (kind != null) {
            sql.append(" AND kind = ?");
            args.add(kind.name());
        }
        if (severity != null) {
            sql.append(" AND severity = ?");
            args.add(severity.name());
        }
        if (source != null && !source.isBlank()) {
            sql.append(" AND source = ?");
            args.add(source);
        }
        if (status != null) {
            sql.append(" AND status = ?");
            args.add(status.name());
        }
        sql.append(" ORDER BY last_at DESC LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), notificationMapper, args.toArray());
    }

    @Override
    public List<Notification> firingAlertsBefore(Instant before, int limit) {
        return jdbc.query("SELECT * FROM notification WHERE company_id = ? AND status = 'FIRING' AND last_at < ? "
                        + "ORDER BY last_at LIMIT ?", notificationMapper, TenantSchema.company(), utc(before), limit);
    }

    @Override
    public int deleteNotificationsBefore(Instant cutoff) {
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM notification_delivery WHERE company_id = ? AND notification_id IN "
                + "(SELECT id FROM notification WHERE company_id = ? AND last_at < ?)", company, company, utc(cutoff));
        return jdbc.update("DELETE FROM notification WHERE company_id = ? AND last_at < ?", company, utc(cutoff));
    }

    // --- deliveries ---

    private final RowMapper<NotificationDelivery> deliveryMapper = (rs, i) -> new NotificationDelivery(rs.getString("id"),
            rs.getString("notification_id"), rs.getString("channel_id"), rs.getString("target"),
            DeliveryState.valueOf(rs.getString("state")), rs.getInt("attempts"), instant(rs, "next_at"),
            empty(rs.getString("error")), instant(rs, "sent_at"), instant(rs, "ack_at"), instant(rs, "created_at"),
            instant(rs, "lease_until"), empty(rs.getString("group_key")));

    private static final String DELIVERY_COLUMNS = "(company_id, id, notification_id, channel_id, target, state, attempts, "
            + "next_at, error, sent_at, ack_at, created_at, lease_until, group_key) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public void saveDelivery(NotificationDelivery d) {
        jdbc.update("REPLACE INTO notification_delivery " + DELIVERY_COLUMNS, TenantSchema.company(), d.id(),
                d.notificationId(), d.channelId(), nn(d.target()), d.state().name(), d.attempts(), utc(d.nextAt()),
                d.error(), utc(d.sentAt()), utc(d.ackAt()), utc(d.createdAt()), utc(d.leaseUntil()), d.groupKey());
    }

    @Override
    public Optional<NotificationDelivery> findDelivery(String id) {
        return jdbc.query("SELECT * FROM notification_delivery WHERE company_id = ? AND id = ?", deliveryMapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<NotificationDelivery> findDelivery(String notificationId, String channelId, String target) {
        return jdbc.query("SELECT * FROM notification_delivery WHERE company_id = ? AND notification_id = ? "
                        + "AND channel_id = ? AND target = ?", deliveryMapper, TenantSchema.company(), notificationId,
                channelId, nn(target)).stream().findFirst();
    }

    @Override
    public List<NotificationDelivery> dueDeliveries(Instant now, int limit) {
        return jdbc.query("SELECT * FROM notification_delivery WHERE company_id = ? AND next_at <= ? "
                        + "AND (state IN ('PENDING', 'HELD') OR (state = 'SENDING' AND (lease_until IS NULL OR lease_until <= ?))) "
                        + "ORDER BY next_at LIMIT ?", deliveryMapper, TenantSchema.company(), utc(now), utc(now), limit);
    }

    @Override
    public int sentSince(String channelId, Instant since) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM notification_delivery WHERE company_id = ? "
                + "AND channel_id = ? AND state = 'SENT' AND sent_at >= ?", Integer.class,
                TenantSchema.company(), channelId, utc(since));
        return n == null ? 0 : n;
    }

    @Override
    public List<NotificationDelivery> deliveriesInGroup(String groupKey, Instant now) {
        return jdbc.query("SELECT * FROM notification_delivery WHERE company_id = ? AND group_key = ? "
                        + "AND next_at <= ? AND state IN ('PENDING', 'HELD') ORDER BY created_at",
                deliveryMapper, TenantSchema.company(), groupKey, utc(now));
    }

    @Override
    public boolean claim(String deliveryId, Instant now, Instant leaseUntil) {
        int taken = jdbc.update("UPDATE notification_delivery SET state = 'SENDING', lease_until = ? "
                        + "WHERE company_id = ? AND id = ? AND next_at <= ? "
                        + "AND (state IN ('PENDING', 'HELD') OR (state = 'SENDING' AND (lease_until IS NULL OR lease_until <= ?)))",
                utc(leaseUntil), TenantSchema.company(), deliveryId, utc(now), utc(now));
        return taken == 1;
    }

    @Override
    public List<NotificationDelivery> deliveriesOf(String notificationId) {
        return jdbc.query("SELECT * FROM notification_delivery WHERE company_id = ? AND notification_id = ? "
                + "ORDER BY created_at", deliveryMapper, TenantSchema.company(), notificationId);
    }

    // --- channels ---

    private final RowMapper<ChannelInstance> channelMapper = (rs, i) -> new ChannelInstance(rs.getString("id"),
            ChannelType.valueOf(rs.getString("type")), rs.getString("name"), empty(rs.getString("target")),
            rs.getBoolean("enabled"), empty(rs.getString("config_cipher")),
            NotificationSeverity.of(rs.getString("min_severity")), rs.getInt("consecutive_failures"),
            instant(rs, "last_success_at"), empty(rs.getString("last_error")), instant(rs, "created_at"));

    private static final String CHANNEL_COLUMNS = "(company_id, id, type, name, target, enabled, config_cipher, "
            + "min_severity, consecutive_failures, last_success_at, last_error, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public List<ChannelInstance> channels() {
        return jdbc.query("SELECT * FROM notification_channel WHERE company_id = ? ORDER BY created_at", channelMapper,
                TenantSchema.company());
    }

    @Override
    public Optional<ChannelInstance> channel(String id) {
        return jdbc.query("SELECT * FROM notification_channel WHERE company_id = ? AND id = ?", channelMapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public void saveChannel(ChannelInstance c) {
        jdbc.update("REPLACE INTO notification_channel " + CHANNEL_COLUMNS, TenantSchema.company(), c.id(),
                c.type().name(), nn(c.name()), nn(c.target()), c.enabled(), c.configCipher(), c.minSeverity().name(),
                c.consecutiveFailures(), utc(c.lastSuccessAt()), c.lastError(), utc(c.createdAt()));
    }

    @Override
    public void deleteChannel(String id) {
        jdbc.update("DELETE FROM notification_channel WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    // --- routes ---

    private final RowMapper<NotificationRoute> routeMapper = (rs, i) -> {
        String kind = rs.getString("match_kind");
        return new NotificationRoute(rs.getString("id"), rs.getString("name"),
                kind == null || kind.isBlank() ? null : NotificationKind.valueOf(kind), empty(rs.getString("match_source")),
                NotificationSeverity.of(rs.getString("min_severity")), labels(rs.getString("labels")),
                rs.getBoolean("enabled"), ids(rs.getString("channel_ids")), rs.getInt("repeat_minutes"),
                rs.getInt("group_minutes"), instant(rs, "created_at"));
    };

    private static final String ROUTE_COLUMNS = "(company_id, id, name, match_kind, match_source, min_severity, labels, "
            + "enabled, channel_ids, repeat_minutes, group_minutes, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public List<NotificationRoute> routes() {
        return jdbc.query("SELECT * FROM notification_route WHERE company_id = ? ORDER BY created_at", routeMapper,
                TenantSchema.company());
    }

    @Override
    public Optional<NotificationRoute> route(String id) {
        return jdbc.query("SELECT * FROM notification_route WHERE company_id = ? AND id = ?", routeMapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public void saveRoute(NotificationRoute r) {
        jdbc.update("REPLACE INTO notification_route " + ROUTE_COLUMNS, TenantSchema.company(), r.id(), nn(r.name()),
                r.kind() == null ? null : r.kind().name(), r.source(), r.minSeverity().name(), json(r.labels()),
                r.enabled(), json(r.channelIds()), r.repeatMinutes(), r.groupMinutes(), utc(r.createdAt()));
    }

    @Override
    public void deleteRoute(String id) {
        jdbc.update("DELETE FROM notification_route WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    // --- silences ---

    private final RowMapper<NotificationSilence> silenceMapper = (rs, i) -> new NotificationSilence(rs.getString("id"),
            empty(rs.getString("source")), labels(rs.getString("labels")), instant(rs, "starts_at"),
            instant(rs, "ends_at"), empty(rs.getString("reason")), empty(rs.getString("created_by")),
            instant(rs, "created_at"));

    private static final String SILENCE_COLUMNS = "(company_id, id, source, labels, starts_at, ends_at, reason, "
            + "created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public List<NotificationSilence> silences() {
        return jdbc.query("SELECT * FROM notification_silence WHERE company_id = ? ORDER BY ends_at DESC", silenceMapper,
                TenantSchema.company());
    }

    @Override
    public void saveSilence(NotificationSilence s) {
        jdbc.update("REPLACE INTO notification_silence " + SILENCE_COLUMNS, TenantSchema.company(), s.id(), s.source(),
                json(s.labels()), utc(s.startsAt()), utc(s.endsAt()), nn(s.reason()), nn(s.createdBy()),
                utc(s.createdAt()));
    }

    @Override
    public void deleteSilence(String id) {
        jdbc.update("DELETE FROM notification_silence WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    // --- detectors ---

    private final RowMapper<NotificationDetector> detectorMapper = (rs, i) -> new NotificationDetector(
            rs.getString("detector_key"), rs.getBoolean("enabled"), rs.getString("threshold_json"),
            rs.getInt("interval_seconds"), instant(rs, "last_run_at"), empty(rs.getString("last_reading")));

    private static final String DETECTOR_COLUMNS = "(company_id, detector_key, enabled, threshold_json, "
            + "interval_seconds, last_run_at, last_reading) VALUES (?, ?, ?, ?, ?, ?, ?)";

    @Override
    public Optional<NotificationDetector> detector(String key) {
        return jdbc.query("SELECT * FROM notification_detector WHERE company_id = ? AND detector_key = ?", detectorMapper,
                TenantSchema.company(), key).stream().findFirst();
    }

    @Override
    public List<NotificationDetector> detectors() {
        return jdbc.query("SELECT * FROM notification_detector WHERE company_id = ? ORDER BY detector_key", detectorMapper,
                TenantSchema.company());
    }

    @Override
    public void saveDetector(NotificationDetector d) {
        jdbc.update("REPLACE INTO notification_detector " + DETECTOR_COLUMNS, TenantSchema.company(), d.key(),
                d.enabled(), d.thresholdJson(), d.intervalSeconds(), utc(d.lastRunAt()), d.lastValue());
    }

    // --- helpers ---

    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            throw new IllegalStateException("cannot encode notification field", e);
        }
    }

    private static Map<String, String> labels(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return JSON.readValue(raw, LABELS);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static List<String> ids(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(raw, IDS);
        } catch (Exception e) {
            return List.of();
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant i) {
        return i == null ? null : LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }

    private static String empty(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
