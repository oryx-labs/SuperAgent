package com.superagent.agent.chat;

import com.superagent.core.settings.SystemSettingStore;
import org.springframework.stereotype.Component;

/** Per-user switch for composer next-reply prediction, kept in the company's settings (off by default). */
@Component
public class ChatSuggestPrefs {

    static final String KEY_PREFIX = "chat.suggest.enabled.";

    private final SystemSettingStore store;

    public ChatSuggestPrefs(SystemSettingStore store) {
        this.store = store;
    }

    public boolean enabled(String user) {
        if (user == null || user.isBlank()) {
            return false;
        }
        String v = store.all().get(KEY_PREFIX + user);
        return v != null && "true".equalsIgnoreCase(v.strip());
    }

    public void setEnabled(String user, boolean enabled) {
        if (user == null || user.isBlank()) {
            return;
        }
        store.put(KEY_PREFIX + user, enabled ? "true" : "false");
    }
}
