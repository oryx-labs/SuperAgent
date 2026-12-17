package com.superagent.core.memory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How a fact list becomes a summary: categories in the order they first appear, facts newest first inside each,
 * capped so the injected text stays small. No I/O.
 */
public final class MemoryRanker {

    public static final int MAX_SUMMARY_CHARS = 3000;
    private static final int MAX_PER_CATEGORY = 25;
    private static final Comparator<MemoryFact> NEWEST_FIRST =
            Comparator.comparing(MemoryFact::updatedAt).thenComparing(MemoryFact::createdAt).reversed();

    /** Renders the summary document; null when there are no facts. {@code heading} is the first line, as given. */
    public static String render(String heading, List<MemoryFact> facts) {
        Map<String, List<MemoryFact>> byCategory = new LinkedHashMap<>();
        facts.stream().filter(f -> f.status() == MemoryFact.Status.ACTIVE).sorted(NEWEST_FIRST)
                .forEach(f -> byCategory.computeIfAbsent(f.category(), k -> new ArrayList<>()).add(f));
        StringBuilder out = new StringBuilder("# ").append(heading).append('\n');
        byCategory.forEach((category, list) -> {
            out.append("\n## ").append(category).append('\n');
            list.stream().limit(MAX_PER_CATEGORY).forEach(f -> out.append("- ").append(oneLine(f.text())).append('\n'));
        });
        String text = out.toString().stripTrailing();
        if (text.length() <= MAX_SUMMARY_CHARS) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_SUMMARY_CHARS - 1)) ? MAX_SUMMARY_CHARS - 1 : MAX_SUMMARY_CHARS;
        return text.substring(0, end).stripTrailing() + "\n（更多条目请用 memory_search 查询）";
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\s*\\n\\s*", " ").strip();
    }

    private MemoryRanker() {
    }
}
