package com.superagent.api.inbox;

import java.util.List;

/** The daily overview: what routine messages arrived, what is still waiting on the person, and anything missed. */
public record InboxDigestDto(String date, List<Group> groups, List<String> openTodos, List<Missed> missed,
                             String text) {

    /** Routine messages of one conversation, newest last. */
    public record Group(String chat, String source, List<String> lines) {}

    /** A high-priority message that reached the person but was never handled. */
    public record Missed(String id, String priority, String from, String text) {}
}
