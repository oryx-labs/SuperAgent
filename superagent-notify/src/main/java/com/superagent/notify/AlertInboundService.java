package com.superagent.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.notify.InboundToken;
import com.superagent.core.notify.InboundTokenStore;
import com.superagent.core.notify.NotificationKind;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Alerts pushed in from a company's monitoring system. Each company issues one or more tokens; the token names the
 * company, so the sender needs no session. Two payload shapes are accepted: Alertmanager's webhook ({"alerts": [...]})
 * and a flat one ({"title": ..., "severity": ...}) for anything else. Every alert becomes a normal notification, so
 * routes, silences, repeats and channels all apply.
 */
@Service
public class AlertInboundService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PREFIX = "nia_";
    /** Alertmanager's own fingerprint when it sends one; otherwise derived from the labels, so a repeat is the same alert. */
    private static final String DEFAULT_SOURCE = "alertmanager";

    private final InboundTokenStore tokens;
    private final NotifyService notify;

    public AlertInboundService(InboundTokenStore tokens, NotifyService notify) {
        this.tokens = tokens;
        this.notify = notify;
    }

    // --- tokens (admins of one company) ---

    /** A token as the page sees it: never the token itself. */
    public record TokenView(String id, String name, boolean disabled, String createdBy, Instant createdAt,
                            Instant lastUsedAt) {

        static TokenView of(InboundToken t) {
            return new TokenView(t.id(), t.name(), t.disabled(), t.createdBy(), t.createdAt(), t.lastUsedAt());
        }
    }

    /** A new token and its plaintext ({@code secret}): the only time it is seen. */
    public record NewToken(TokenView token, String secret) {
    }

    public List<TokenView> list() {
        return tokens.byCompany(TenantContext.require()).stream().map(TokenView::of).toList();
    }

    public NewToken create(String name, String by) {
        String company = TenantContext.require();
        String token = secret();
        InboundToken created = new InboundToken(UUID.randomUUID().toString(), company, label(name), hash(token), false,
                by, Instant.now(), null);
        tokens.create(created);
        return new NewToken(TokenView.of(created), token);
    }

    public TokenView update(String id, String name, Boolean disabled) {
        InboundToken existing = own(id);
        InboundToken saved = existing.renamed(name == null || name.isBlank() ? existing.name() : label(name))
                .withDisabled(disabled == null ? existing.disabled() : disabled);
        tokens.update(saved);
        return TokenView.of(saved);
    }

    public void delete(String id) {
        tokens.delete(own(id).id());
    }

    private InboundToken own(String id) {
        String company = TenantContext.require();
        return tokens.find(id).filter(t -> company.equals(t.companyId()))
                .orElseThrow(() -> new NotFoundException("No such inbound token: " + id));
    }

    // --- receiving ---

    /** What one push turned into. */
    public record Accepted(int alerts) {
    }

    /**
     * Records the alerts in {@code body} for the company the token belongs to. {@code empty} when no enabled token
     * has this value: the caller answers 404, never whether the token exists but is disabled.
     */
    public Optional<Accepted> accept(String token, String body) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String given = hash(token.strip());
        Optional<InboundToken> found = tokens.byHash(given);
        if (found.isEmpty() || found.get().disabled()
                || !MessageDigest.isEqual(given.getBytes(StandardCharsets.US_ASCII),
                found.get().tokenHash().getBytes(StandardCharsets.US_ASCII))) {
            return Optional.empty();
        }
        InboundToken t = found.get();
        int count = TenantContext.call(t.companyId(), () -> ingest(body));
        tokens.update(t.used(Instant.now()));
        return Optional.of(new Accepted(count));
    }

    /** Runs under the token's company, so the notifications are that company's. */
    private int ingest(String body) {
        JsonNode root;
        try {
            root = JSON.readTree(body == null || body.isBlank() ? "{}" : body);
        } catch (Exception e) {
            throw new IllegalArgumentException("不是合法的 JSON：" + e.getMessage());
        }
        JsonNode alerts = root.path("alerts");
        if (alerts.isArray()) {
            int n = 0;
            for (JsonNode alert : alerts) {
                accept(alert, root);
                n++;
            }
            return n;
        }
        accept(root, root);
        return 1;
    }

    private void accept(JsonNode alert, JsonNode payload) {
        Map<String, String> labels = labels(alert.path("labels"));
        String source = first(alert.path("source").asText(null), payload.path("source").asText(null),
                labels.get("source"), DEFAULT_SOURCE);
        String status = first(alert.path("status").asText(null), payload.path("status").asText(null), "firing");
        String summary = first(alert.path("annotations").path("summary").asText(null),
                alert.path("summary").asText(null), labels.get("alertname"), "外部告警");
        String description = first(alert.path("annotations").path("description").asText(null),
                alert.path("body").asText(null), payload.path("body").asText(null), "");
        String severity = first(alert.path("severity").asText(null), payload.path("severity").asText(null),
                labels.get("severity"), "info");
        String fingerprint = first(alert.path("fingerprint").asText(null), payload.path("fingerprint").asText(null),
                derive(source, labels));
        String link = first(alert.path("annotations").path("runbook_url").asText(null), labels.get("runbook_url"),
                alert.path("link").asText(null), payload.path("link").asText(null));

        if ("resolved".equalsIgnoreCase(status)) {
            notify.resolve(fingerprint, description.isBlank() ? "已恢复：" + summary : description);
            return;
        }
        NotificationMessage message = new NotificationMessage(NotificationKind.ALERT, source, severity(severity),
                summary, description, link.isBlank() ? null : link, labels, fingerprint, null, true);
        notify.record(message);
    }

    private static Map<String, String> labels(JsonNode node) {
        Map<String, String> labels = new LinkedHashMap<>();
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                labels.put(entry.getKey(), entry.getValue().asText(""));
            }
        }
        return labels;
    }

    /** Alertmanager's severity names and the usual Prometheus ones, onto the four the channels know. */
    static NotificationSeverity severity(String value) {
        String v = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
        return switch (v) {
            case "critical", "page", "fatal", "p1" -> NotificationSeverity.CRITICAL;
            case "error", "major", "high", "p2" -> NotificationSeverity.MAJOR;
            case "warning", "warn", "minor", "medium", "p3" -> NotificationSeverity.MINOR;
            default -> NotificationSeverity.INFO;
        };
    }

    /** No fingerprint sent: the same labels must mean the same alert, or every repeat would open a new one. */
    private static String derive(String source, Map<String, String> labels) {
        String canonical = labels.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce(source, (a, b) -> a + "|" + b);
        return "in" + hash(canonical).substring(0, 32);
    }

    private static String first(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.strip();
            }
        }
        return "";
    }

    private static String label(String name) {
        String n = name == null ? "" : name.strip();
        return n.isEmpty() ? "监控系统" : n.length() > 128 ? n.substring(0, 128) : n;
    }

    private static String secret() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
