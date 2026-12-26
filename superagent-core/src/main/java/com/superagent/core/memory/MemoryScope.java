package com.superagent.core.memory;

/** Whose memory a fact belongs to: one agent, one task run, one project, one user, or the whole company. */
public enum MemoryScope {
    AGENT, TASK, PROJECT, COMPANY, USER
}
