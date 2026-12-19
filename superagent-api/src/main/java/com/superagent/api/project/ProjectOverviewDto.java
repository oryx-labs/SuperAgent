package com.superagent.api.project;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** A project at a glance: its work counts, this month's spend against its budget, and where the money went. */
public record ProjectOverviewDto(
        String projectId,
        Instant monthStart,
        int tasksTotal,
        int tasksRunning,
        int tasksDone,
        int tasksFailed,
        int requirementsTodo,
        int requirementsDoing,
        int requirementsDone,
        BigDecimal monthSpend,
        /** The project's monthly budget in USD, or null when none is set. */
        BigDecimal budget,
        List<SpendDay> days,
        List<SpendAgent> agents,
        List<SpendTask> tasks) {

    public record SpendDay(String day, BigDecimal spend) {
    }

    public record SpendAgent(String agentId, String agentName, BigDecimal spend) {
    }

    public record SpendTask(String taskId, String title, BigDecimal spend) {
    }
}
