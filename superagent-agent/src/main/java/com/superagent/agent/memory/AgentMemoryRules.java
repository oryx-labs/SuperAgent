package com.superagent.agent.memory;

import com.superagent.core.chat.ChatMessage;
import com.superagent.core.chat.MessageRole;
import com.superagent.core.memory.MemoryFact;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The memory spec and the rules around it, kept free of I/O: when to distil, what a new session reads of earlier
 * conversation, what the model is asked, and what of its answer is accepted. The model answers in one operation per
 * line, so nothing but a well-formed change is ever applied.
 */
final class AgentMemoryRules {

    /** The model's answer when this conversation changes nothing worth remembering. */
    static final String NONE = "NONE";
    static final int MAX_FACT_CHARS = 500;
    static final int MAX_CATEGORY_CHARS = 36;
    /** Facts shown to the model at once; more are reachable through memory_search. */
    static final int MAX_PROMPT_FACTS = 200;
    private static final int MAX_TRANSCRIPT_CHARS = 40_000;
    private static final int MAX_MESSAGE_CHARS = 2_000;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    /** One change the model asked for. {@code factId} is null for ADD. */
    record Op(Kind kind, String factId, String category, String text) {
        enum Kind { ADD, UPDATE, DELETE }
    }

    /**
     * Distil when the conversation has settled (no new message for {@code settle}, so a live exchange isn't
     * cut in half) and there is enough of it: {@code minMessages} new ones, or any once it's been idle {@code idle}.
     */
    static boolean due(List<ChatMessage> fresh, Instant now, int minMessages, Duration settle, Duration idle) {
        if (fresh.isEmpty()) {
            return false;
        }
        Instant last = fresh.get(fresh.size() - 1).createdAt();
        if (last.plus(settle).isAfter(now)) {
            return false;
        }
        return fresh.size() >= minMessages || !last.plus(idle).isAfter(now);
    }

    /** A long message carried over shows at least this much of itself (its start and its end). */
    private static final int MIN_LONG_SHOWN = 4_000;

    /**
     * What a new session reads of the conversation so far: as many of the latest messages as fit in {@code budget}
     * characters, oldest first. Whole messages, however long, while they fit; the one that doesn't is shown by its
     * start and end with how much is left out (and its id, to read it in full).
     */
    static String carryOver(List<ChatMessage> messages, ZoneId zone, int budget) {
        return carryOver(messages, zone, budget, MIN_LONG_SHOWN);
    }

    static String chatCarryOver(List<ChatMessage> messages, ZoneId zone, int budget) {
        return carryOver(messages, zone, budget, 0);
    }

    private static String carryOver(List<ChatMessage> messages, ZoneId zone, int budget, int minimum) {
        List<String> lines = new ArrayList<>();
        int left = budget;
        for (int i = messages.size() - 1; i >= 0 && left > 0; i--) {
            ChatMessage m = messages.get(i);
            String body = m.content() == null ? "" : m.content().strip();
            if (body.isEmpty()) {
                continue;
            }
            String head = "[" + STAMP.format(m.createdAt().atZone(zone)) + "] " + who(m) + "：";
            if (head.length() + body.length() > left) {
                if (minimum == 0 && left < head.length() + 120) break;
                int room = Math.max(minimum, left - head.length() - 120);
                if (room < body.length()) {
                    int end = room / 3;
                    body = body.substring(0, room - end) + "\n\n…（中间省略 " + (body.length() - room) + " 字；完整原文用 "
                            + "chat_history_read 读取消息 " + m.id() + "）…\n\n" + body.substring(body.length() - end);
                }
                left = 0; // the oldest one that still shows: nothing before it fits
            } else {
                left -= head.length() + body.length();
            }
            lines.add(0, head + body);
        }
        return String.join("\n\n", lines);
    }

    private static String who(ChatMessage m) {
        return m.role() == MessageRole.USER ? "用户" : m.role() == MessageRole.ASSISTANT ? "助手" : "系统";
    }

    /** Oldest first, most recent kept when it doesn't all fit. */
    static String transcript(List<ChatMessage> messages, ZoneId zone) {
        List<String> lines = new ArrayList<>();
        int total = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage m = messages.get(i);
            String body = m.content() == null ? "" : m.content().strip();
            if (body.isEmpty()) {
                continue;
            }
            if (body.length() > MAX_MESSAGE_CHARS) {
                body = body.substring(0, MAX_MESSAGE_CHARS) + "…";
            }
            String who = m.role() == MessageRole.USER ? "用户" : m.role() == MessageRole.ASSISTANT ? "助手" : "系统";
            String line = "[" + STAMP.format(m.createdAt().atZone(zone)) + "] " + who + "：" + body;
            if (total + line.length() > MAX_TRANSCRIPT_CHARS) {
                break;
            }
            lines.add(0, line);
            total += line.length();
        }
        return String.join("\n\n", lines);
    }

    /**
     * What the distilling model is asked: the facts worth keeping, stated one change per line. {@code pinned} facts
     * were written by a person and the model may neither rewrite nor drop them.
     */
    static String factsPrompt(String agentName, List<MemoryFact> facts, String transcript) {
        StringBuilder existing = new StringBuilder();
        facts.stream().limit(MAX_PROMPT_FACTS).forEach(f -> existing.append("- ").append(f.id()).append("｜")
                .append(f.category()).append('｜').append(f.pinned() ? "人写" : "整理").append('｜')
                .append(oneLine(f.text())).append('\n'));
        return """
                你负责整理 Agent「%s」的长期记忆。下面是它现有的记忆条目，以及它和用户之间新发生的对话。
                请判断新对话里有没有**以后仍然有用**的信息，据此输出要做的改动。

                ## 记什么（宁缺毋滥）
                - 只记以后的对话真正用得上的：用户的身份背景、偏好与习惯、对项目的理解、已做出的决定和约定、
                  踩过的坑、进行中的事项与待办、需要记住的关键事实（名称、数字、链接、结论）。
                - 不记：寒暄客套、一次性的问答、已经结束且不再相关的细节、可以随时重新查到的通用知识、
                  对话过程本身（「用户问了…助手答了…」）。
                - 不确定有没有价值的，什么都不做。

                ## 输出（每条改动一行，不要解释，不要代码块）
                - `ADD|类别|内容`：新记一条。
                - `UPDATE|条目id|类别|内容`：改写一条已有条目（合并重复、纠正过时信息）。
                - `DELETE|条目id`：一条已不再成立的条目。
                - 没有任何要改的，只输出 `NONE`。
                - 常用类别：项目理解、用户偏好、工作约定、踩过的坑、进行中与待办、关键事实；也可以用更贴切的类别。
                - 每条一行、短句，写结论不写过程，单条不超过 %d 字；新旧冲突以新的为准。
                - 标着「人写」的条目是用户亲手写的：不要 UPDATE 也不要 DELETE。

                ## 现有记忆
                %s
                ## 新对话
                %s
                """.formatted(agentName, MAX_FACT_CHARS,
                existing.isEmpty() ? "（暂无）\n" : existing.toString(), transcript);
    }

    /**
     * Reads the model's answer: one operation per line, anything unrecognised dropped. Null when the answer is
     * neither {@code NONE} nor a single usable operation (a model off the protocol must not change memory).
     */
    static List<Op> parseOps(String raw) {
        String text = raw == null ? "" : raw.strip();
        if (text.startsWith("```")) { // models sometimes fence the answer despite being told not to
            text = text.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "").strip();
        }
        boolean none = text.equals(NONE) || (text.length() < 40 && text.contains(NONE));
        List<Op> ops = new ArrayList<>();
        for (String line : text.split("\n")) {
            String l = line.strip().replaceAll("^[-*]\\s*", "");
            int bar = l.indexOf('|');
            if (bar < 0) {
                continue;
            }
            String verb = l.substring(0, bar).strip().toUpperCase(Locale.ROOT);
            String[] rest = l.substring(bar + 1).split("\\|", -1);
            for (int i = 0; i < rest.length; i++) {
                rest[i] = rest[i].strip();
            }
            if (verb.equals("ADD") && rest.length >= 2 && !rest[0].isEmpty() && !rest[1].isEmpty()) {
                ops.add(new Op(Op.Kind.ADD, null, rest[0], rest[1]));
            } else if (verb.equals("UPDATE") && rest.length >= 3 && !rest[0].isEmpty() && !rest[2].isEmpty()) {
                ops.add(new Op(Op.Kind.UPDATE, rest[0], rest[1].isEmpty() ? null : rest[1], rest[2]));
            } else if (verb.equals("DELETE") && rest.length >= 1 && !rest[0].isEmpty()) {
                ops.add(new Op(Op.Kind.DELETE, rest[0], null, null));
            }
        }
        if (ops.isEmpty() && !none) {
            return null;
        }
        return ops;
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\s*\\n\\s*", " ").strip();
    }

    private AgentMemoryRules() {
    }
}
