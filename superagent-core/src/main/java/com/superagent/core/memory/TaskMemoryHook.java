package com.superagent.core.memory;

/**
 * Told when a task is done, so what it learned can be promoted into the memory of the agent that ran it. Optional:
 * without it (or without an agent) a task's facts simply stay with the task.
 */
public interface TaskMemoryHook {

    void taskFinished(String taskId);
}
