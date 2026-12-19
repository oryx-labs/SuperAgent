package com.superagent.task;

import com.superagent.core.settings.SystemSettingStore;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Which plugins a company has turned off (System settings → Tasks). Everything is on by default; the disabled kinds
 * are kept with the company's other settings under {@code plugin.disabled}.
 */
@Component
public class PluginAvailability {

    static final String KEY = "plugin.disabled";

    private final SystemSettingStore store;

    public PluginAvailability(SystemSettingStore store) {
        this.store = store;
    }

    public Set<String> disabled() {
        String v = store.all().get(KEY);
        if (v == null || v.isBlank()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String part : v.split(",")) {
            String k = part.strip().toLowerCase(Locale.ROOT);
            if (!k.isEmpty()) {
                out.add(k);
            }
        }
        return out;
    }

    public boolean enabled(String kind) {
        return kind == null || !disabled().contains(kind.strip().toLowerCase(Locale.ROOT));
    }

    /** Turns a plugin on or off for the company; returns whether it is now enabled. */
    public boolean set(String kind, boolean enabled) {
        String k = kind.strip().toLowerCase(Locale.ROOT);
        Set<String> now = new LinkedHashSet<>(disabled());
        if (enabled) {
            now.remove(k);
        } else {
            now.add(k);
        }
        store.put(KEY, now.isEmpty() ? null : String.join(",", now));
        return enabled;
    }
}
