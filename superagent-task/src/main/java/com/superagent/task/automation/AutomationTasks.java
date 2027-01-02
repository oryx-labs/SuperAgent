package com.superagent.task.automation;

import com.superagent.api.task.CreateTaskRequest;
import com.superagent.core.task.Task;
import com.superagent.core.task.TaskStatus;
import com.superagent.core.task.TaskStore;
import com.superagent.task.TaskService;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** What automations need from the task system: start a task, read its status, stop it. */
@Component
class AutomationTasks {

    private final TaskService taskService;
    private final TaskStore tasks;

    AutomationTasks(TaskService taskService, TaskStore tasks) {
        this.taskService = taskService;
        this.tasks = tasks;
    }

    /** Starts a task owned by {@code owner}; returns its id. */
    String start(CreateTaskRequest request, String owner) {
        return taskService.create(request, owner).id();
    }

    void stop(String taskId, String owner) {
        taskService.stop(taskId, owner);
    }

    /** Delivered and waiting on something outside (an open pull request), not working any more. */
    boolean waitsOnOutside(String taskId) {
        return taskService.waitsOnOutside(taskId);
    }

    Optional<TaskStatus> status(String taskId) {
        return tasks.findTask(taskId).map(Task::status);
    }
}
