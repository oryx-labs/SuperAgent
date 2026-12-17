package com.superagent.agent.memory;

import java.util.Map;

/**
 * Memory categories: open-ended names, with a few suggested ones, the old fixed headings keeping their meaning.
 * A fact is one line; nothing here renders a document any more (that is {@code MemoryRanker}).
 */
final class MemorySections {

    static final String OTHER = "其他";
    private static final Map<String, String> LEGACY = Map.of(
            "关于用户", "用户偏好",
            "目标与项目", "项目理解",
            "决定与约定", "工作约定");

    static String category(String raw) {
        String c = raw == null ? "" : raw.strip().replaceAll("^#+\\s*", "").replaceAll("\\s*\\n\\s*", " ");
        if (c.isEmpty()) {
            return OTHER;
        }
        return LEGACY.getOrDefault(c, c);
    }

    private MemorySections() {
    }
}
