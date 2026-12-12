package com.superagent.event.channel;

import com.superagent.core.channel.ChannelChatBinding;
import com.superagent.core.channel.ChannelChatBindingStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Which project a chat feeds: bound by the project owner or an administrator; one binding per chat. */
@Service
public class ChannelChatBindingService {

    private final ChannelChatBindingStore store;

    public ChannelChatBindingService(ChannelChatBindingStore store) {
        this.store = store;
    }

    public ChannelChatBinding bind(String channel, String chatId, String projectId, String actor) {
        if (blank(channel) || blank(chatId) || blank(projectId)) {
            throw new IllegalArgumentException("渠道、会话和项目都要填");
        }
        ChannelChatBinding existing = store.find(channel, chatId).orElse(null);
        Instant now = Instant.now();
        ChannelChatBinding binding = new ChannelChatBinding(channel, chatId, projectId, actor,
                existing == null ? now : existing.createdAt(), now);
        store.save(binding);
        return binding;
    }

    public void unbind(String channel, String chatId) {
        store.delete(channel, chatId);
    }

    public Optional<ChannelChatBinding> find(String channel, String chatId) {
        return chatId == null ? Optional.empty() : store.find(channel, chatId);
    }

    public List<ChannelChatBinding> byProject(String projectId) {
        return store.byProject(projectId);
    }

    public List<ChannelChatBinding> list() {
        return store.list();
    }

    /** The chat's group-robot webhook (DingTalk / WeCom), or null when none is configured. */
    public String robotWebhook(String channel, String chatId) {
        return find(channel, chatId).map(ChannelChatBinding::robotWebhook).orElse(null);
    }

    public ChannelChatBinding setRobotWebhook(String channel, String chatId, String webhook) {
        ChannelChatBinding existing = store.find(channel, chatId)
                .orElseThrow(() -> new IllegalArgumentException("先把这个群绑定到项目，再配置群机器人"));
        if (webhook == null || webhook.isBlank()) {
            throw new IllegalArgumentException("Webhook 地址要填");
        }
        ChannelChatBinding next = existing.withRobotWebhook(webhook.strip());
        store.save(next);
        return next;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
