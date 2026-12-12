package com.superagent.event.orgsync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.org.OrgSyncEvent;
import com.superagent.core.org.OrgSyncEventStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.integration.IntegrationService;
import com.superagent.platform.org.OrgSuiteService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The company's directory change callback: the office suite says someone joined, left or moved, and the sync runs
 * then instead of waiting for the hour. Requests are verified, a redelivered event is dropped by its provider id, and
 * a burst costs one sync per company (a short debounce). A change notification only wakes the sync up — the sync
 * itself reads the directory, so an event that says the wrong thing can't write the wrong thing.
 */
@Service
public class OrgSyncWebhookService {

    private static final Logger log = LoggerFactory.getLogger(OrgSyncWebhookService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long DEBOUNCE_MILLIS = 60_000;
    /** A signed callback older than this is treated as a replay and refused. */
    private static final long MAX_CLOCK_SKEW_MILLIS = 10 * 60_000;

    private final OrgSuiteService suite;
    private final OrgSyncService sync;
    private final OrgSyncEventStore events;
    private final IntegrationService integrations;
    private final Map<String, Long> lastRequested = new ConcurrentHashMap<>();
    private final ExecutorService work = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "org-sync-webhook");
        t.setDaemon(true);
        return t;
    });

    public OrgSyncWebhookService(OrgSuiteService suite, OrgSyncService sync, OrgSyncEventStore events,
                                 IntegrationService integrations) {
        this.suite = suite;
        this.sync = sync;
        this.events = events;
        this.integrations = integrations;
    }

    /**
     * The provider's URL check. WeCom echoes a signed challenge; Feishu and DingTalk answer their own POST instead.
     *
     * @return the body to echo, or null when the request carries no valid proof
     */
    public String verify(String provider, String companyId, Map<String, String> query) {
        if (!IntegrationService.WECOM.equals(provider)) {
            return null;
        }
        return TenantContext.call(companyId, () -> {
            String token = integrations.value(IntegrationService.WECOM, "callbackToken").orElse(null);
            String echo = query.get("echostr");
            String signature = query.get("msg_signature");
            if (token == null || echo == null || signature == null || !fresh(query.get("timestamp"))
                    || !wecomSignature(token, query.get("timestamp"), query.get("nonce"), echo).equals(signature)) {
                return null;
            }
            return echo;
        });
    }

    /** One change notification: verified, remembered by its id, then the sync is asked to run soon. */
    public String receive(String provider, String companyId, Map<String, String> query, String body) {
        return TenantContext.call(companyId, () -> {
            if (!provider.equals(suite.get().provider())) {
                return ""; // not the directory this company follows
            }
            String eventId;
            String eventType;
            try {
                switch (provider) {
                    case IntegrationService.FEISHU -> {
                        JsonNode root = JSON.readTree(body);
                        if ("url_verification".equals(root.path("type").asText())) {
                            return tokenOk(IntegrationService.FEISHU, root.path("token").asText(null))
                                    ? root.path("challenge").asText("") : "";
                        }
                        JsonNode header = root.path("header");
                        if (!tokenOk(IntegrationService.FEISHU, header.path("token").asText(null))) {
                            return "";
                        }
                        eventId = header.path("event_id").asText(sha256(body));
                        eventType = header.path("event_type").asText(null);
                    }
                    case IntegrationService.WECOM -> {
                        JsonNode root = JSON.readTree(body);
                        String token = integrations.value(IntegrationService.WECOM, "callbackToken").orElse(null);
                        String encrypted = root.path("Encrypt").asText("");
                        String signature = query.get("msg_signature");
                        if (token == null || encrypted.isEmpty() || signature == null || !fresh(query.get("timestamp"))
                                || !wecomSignature(token, query.get("timestamp"), query.get("nonce"), encrypted)
                                .equals(signature)) {
                            return "";
                        }
                        eventId = sha256(body);
                        eventType = root.path("Event").asText(null);
                    }
                    case IntegrationService.DINGTALK -> {
                        if (!dingtalkSignatureOk(query)) {
                            return "";
                        }
                        eventId = sha256(body);
                        eventType = JSON.readTree(body).path("EventType").asText(null);
                    }
                    default -> {
                        return "";
                    }
                }
            } catch (Exception e) {
                log.warn("directory callback ({}) could not be read: {}", provider, e.toString());
                return "";
            }
            if (events.add(new OrgSyncEvent(provider, eventId, eventType, Instant.now()))) {
                requestSync(companyId);
            }
            return "";
        });
    }

    /** At most one sync a minute per company: directory changes come in bursts. */
    void requestSync(String companyId) {
        long now = System.currentTimeMillis();
        Long previous = lastRequested.get(companyId);
        if (previous != null && now - previous < DEBOUNCE_MILLIS) {
            return;
        }
        lastRequested.put(companyId, now);
        Runnable task = TenantContext.wrap(() -> {
            try {
                if (sync.scheduled()) {
                    sync.sync();
                }
            } catch (RuntimeException e) {
                log.warn("directory sync after a change notification failed for {}: {}", companyId, e.toString());
            }
        });
        work.execute(task);
    }

    /** The verification token must be configured and match; without one the callback is refused. */
    private boolean tokenOk(String provider, String token) {
        String expected = integrations.value(provider, "verificationToken").orElse(null);
        return expected != null && expected.equals(token);
    }

    /** DingTalk signs an HTTP push over {@code timestamp + "\n" + app secret}, base64-encoded. */
    private boolean dingtalkSignatureOk(Map<String, String> query) {
        String secret = integrations.value(IntegrationService.DINGTALK, "clientSecret").orElse(null);
        String timestamp = query.get("timestamp");
        String signature = query.get("signature");
        if (secret == null || timestamp == null || signature == null || !fresh(timestamp)) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = Base64.getEncoder()
                    .encodeToString(mac.doFinal((timestamp + "\n" + secret).getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    /** The signed timestamp must be recent. Providers send seconds or milliseconds; either is accepted. */
    private static boolean fresh(String timestamp) {
        try {
            long ts = Long.parseLong(timestamp.strip());
            long millis = ts < 1_000_000_000_000L ? ts * 1000 : ts;
            return Math.abs(System.currentTimeMillis() - millis) <= MAX_CLOCK_SKEW_MILLIS;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** WeCom/Feishu-style callback proof: sha1 over the token, timestamp, nonce and payload, sorted. */
    private static String wecomSignature(String token, String timestamp, String nonce, String payload) {
        String[] parts = {token, timestamp == null ? "" : timestamp, nonce == null ? "" : nonce,
                payload == null ? "" : payload};
        Arrays.sort(parts);
        return sha1(String.join("", parts));
    }

    private static String sha1(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-1 is always available", e);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    @PreDestroy
    void shutdown() {
        work.shutdownNow();
    }
}
