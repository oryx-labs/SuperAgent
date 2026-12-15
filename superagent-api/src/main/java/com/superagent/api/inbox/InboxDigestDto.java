package com.superagent.api.inbox;

import java.util.List;

/** The daily overview: routine messages, unhandled urgent ones, open to-dos, and project traffic kept apart. */
public record InboxDigestDto(String date, List<Group> groups, List<String> openTodos, List<Missed> missed,
                             String text, List<ProjectGroup> projects) {

    /** The pre-project-grouping shape, so older callers and tests keep compiling. */
    public InboxDigestDto(String date, List<Group> groups, List<String> openTodos, List<Missed> missed, String text) {
        this(date, groups, openTodos, missed, text, List.of());
    }

    /** Routine messages of one conversation, newest last. */
    public record Group(String chat, String source, List<String> lines) {}

    /** Routine messages of one project, newest last. */
    public record ProjectGroup(String projectId, String name, List<String> lines) {}

    /** A high-priority message that reached the person but was never handled. */
    public record Missed(String id, String priority, String from, String text) {}
}
