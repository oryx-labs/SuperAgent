package com.superagent.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.notify.ChannelInstance;
import com.superagent.core.notify.ChannelType;
import com.superagent.core.notify.Notification;
import com.superagent.core.notify.NotifyChannelPlugin;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Channels written in code: the instance's configuration names one ({@code {"plugin": "<name>"}}) and the plugin
 * sends. Everything else — routes, repeats, retries, the delivery record — works as for a built-in channel.
 */
@Component
public class PluginChannel implements NotifyChannel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> CONFIG = new TypeReference<>() { };

    private final Map<String, NotifyChannelPlugin> plugins = new LinkedHashMap<>();

    public PluginChannel(java.util.List<NotifyChannelPlugin> plugins) {
        plugins.forEach(p -> this.plugins.put(p.name(), p));
    }

    @Override
    public ChannelType type() {
        return ChannelType.PLUGIN;
    }

    @Override
    public void send(ChannelInstance channel, Notification n, String config, String target) throws Exception {
        Map<String, String> cfg = config == null || config.isBlank() ? Map.of() : JSON.readValue(config, CONFIG);
        String name = cfg.get("plugin");
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("这个渠道没有指定插件（配置里填 plugin）");
        }
        NotifyChannelPlugin plugin = plugins.get(name.strip());
        if (plugin == null) {
            throw new IllegalArgumentException("没有名为「" + name + "」的渠道插件");
        }
        plugin.send(channel, n, config, target);
    }
}
