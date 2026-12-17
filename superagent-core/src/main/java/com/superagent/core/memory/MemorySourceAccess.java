package com.superagent.core.memory;

/**
 * Whether the reader may see what a fact came from. A fact whose {@code source_ref} names something the reader cannot
 * see (a task, a file, an external knowledge base they have not authorised) is not shown at all, so remembering never
 * becomes a way around permissions. A fact without a source (a person's own note, or a conversation the reader can
 * already reach through the agent or project) is always visible.
 */
public interface MemorySourceAccess {

    boolean canRead(String sourceRef, String reader);

    /** No filtering: for deployments and tests without the checks. */
    MemorySourceAccess OPEN = (sourceRef, reader) -> true;
}
