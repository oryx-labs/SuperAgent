package com.superagent.platform.integration;

import com.superagent.core.error.NotFoundException;
import com.superagent.core.integration.IntegrationChanged;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.platform.settings.SettingsService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * How each messaging channel receives events: a long connection dialled out, or a callback URL. Stored per company
 * as {@code integration.<channel>.mode}; {@code auto} picks the mode this deployment can actually use. A mode is
 * only offered when its transport exists, so a wrong setting can't silently stop a channel from receiving.
 */
@Service
public class ChannelModeService {

    public static final String AUTO = "auto";
    public static final String LONG = "long";
    public static final String WEBHOOK = "webhook";
    public static final String POLL = "poll";
    public static final String GATEWAY = "gateway";

    /**
     * What each channel can do today. Feishu and DingTalk gain {@link #WEBHOOK} when their callback transports are
     * built; listing a mode here before then would let an admin switch a channel off.
     */
    private static final Map<String, Set<String>> SUPPORTED = Map.of(
            IntegrationService.FEISHU, Set.of(AUTO, LONG, WEBHOOK),
            IntegrationService.DINGTALK, Set.of(AUTO, LONG, WEBHOOK),
            IntegrationService.WECOM, Set.of(AUTO, WEBHOOK),
            IntegrationService.WECHAT_MP, Set.of(AUTO, WEBHOOK),
            IntegrationService.QQ_BOT, Set.of(AUTO, WEBHOOK),
            IntegrationService.SLACK, Set.of(AUTO, WEBHOOK),
            IntegrationService.WECHAT_PERSONAL, Set.of(AUTO, GATEWAY),
            IntegrationService.QQ_PERSONAL, Set.of(AUTO, GATEWAY));

    private final SystemSettingStore store;
    private final ApplicationEventPublisher publisher;

    public ChannelModeService(SystemSettingStore store, ApplicationEventPublisher publisher) {
        this.store = store;
        this.publisher = publisher;
    }

    public boolean isChannel(String key) {
        return SUPPORTED.containsKey(key);
    }

    /** The saved mode; {@code auto} when none was chosen. */
    public String mode(String channel) {
        String v = blank(store.all().get(name(channel)));
        return v == null ? AUTO : v;
    }

    /** The modes this channel offers, in a stable order. */
    public List<String> supportedModes(String channel) {
        Set<String> supported = requireChannel(channel);
        return List.of(AUTO, LONG, WEBHOOK, POLL, GATEWAY).stream().filter(supported::contains).toList();
    }

    /**
     * The mode in use: a saved choice is honoured; {@code auto} takes the only transport the channel has, or — when
     * it has both — the callback when this server has a public address.
     */
    public String effectiveMode(String channel) {
        Set<String> supported = requireChannel(channel);
        String configured = mode(channel);
        if (!AUTO.equals(configured) && supported.contains(configured)) {
            return configured;
        }
        boolean webhook = supported.contains(WEBHOOK);
        boolean longConnection = supported.contains(LONG);
        if (webhook && !longConnection) {
            return WEBHOOK;
        }
        if (longConnection && !webhook) {
            return LONG;
        }
        return webhook && blank(store.all().get(SettingsService.PUBLIC_URL)) != null ? WEBHOOK : LONG;
    }

    public boolean longConnection(String channel) {
        return LONG.equals(effectiveMode(channel));
    }

    /** Saves the mode; a channel's connectors reconnect as the change is published. */
    public void setMode(String channel, String mode) {
        Set<String> supported = requireChannel(channel);
        String next = mode == null ? "" : mode.strip().toLowerCase(Locale.ROOT);
        if (!supported.contains(next)) {
            throw new IllegalArgumentException("连接方式只能是 "
                    + String.join(" / ", supportedModes(channel)));
        }
        store.put(name(channel), next);
        publisher.publishEvent(new IntegrationChanged(channel));
    }

    private static Set<String> requireChannel(String channel) {
        Set<String> supported = SUPPORTED.get(channel);
        if (supported == null) {
            throw new NotFoundException("No such channel: " + channel);
        }
        return supported;
    }

    private static String name(String channel) {
        return "integration." + channel + ".mode";
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip().toLowerCase(Locale.ROOT);
    }
}
