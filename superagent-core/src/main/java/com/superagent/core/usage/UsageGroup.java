package com.superagent.core.usage;

/** What a usage aggregate groups by: a day (in a time zone), person, agent, project, task, model, source or step. */
public enum UsageGroup {
    DAY,
    HOUR,
    USER,
    AGENT,
    PROJECT,
    TASK,
    MODEL,
    SOURCE,
    STEP
}
