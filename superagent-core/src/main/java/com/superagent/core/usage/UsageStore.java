package com.superagent.core.usage;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Token usage records, kept as they come; read back by task or by time. */
public interface UsageStore {

    void save(UsageRecord record);

    /**
     * Replaces the counts and costs of the record with {@code record.id()} (a one-off repair of rows an older version
     * got wrong; usage is otherwise only appended).
     */
    default void correct(UsageRecord record) {
        throw new UnsupportedOperationException("This usage store can't correct records");
    }

    /**
     * The newest chat or SuperAgent record of a session (this company's), or null: the largest context a single
     * request of its last turn read ({@link UsageRecord#contextTokens()}), not the turn's sum over requests.
     */
    UsageRecord latestChatTurn(String sessionId);

    /** A task's records, oldest first. */
    List<UsageRecord> forTask(String taskId);

    /** The records of one managed run (its gateway settlements and its CLI's own rows), oldest first. */
    default List<UsageRecord> forRun(String runId) {
        return List.of();
    }

    /** The records of these chat replies or task turns, oldest first. */
    default List<UsageRecord> forMessages(java.util.Collection<String> messageIds) {
        return List.of();
    }

    /** Records from {@code from} (inclusive) to {@code to} (exclusive), oldest first; {@code user} null = everyone's. */
    List<UsageRecord> between(String user, Instant from, Instant to);

    /**
     * Usage between {@code from} and {@code to}, after the report-mode dedupe, added up by the requested groups and
     * model. Stores with SQL aggregation (the JDBC one) override this; the default reads the rows and groups them here.
     */
    default List<UsageBucket> aggregate(UsageAggregateQuery query) {
        List<UsageRecord> rows = UsageRows.reportRows(query.mode(), between(null, query.from(), query.to()));
        ZoneId zone = query.zone();
        DateTimeFormatter hour = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:00");
        Map<List<String>, Acc> groups = new LinkedHashMap<>();
        for (UsageRecord r : rows) {
            if (query.users() != null && !query.users().contains(r.user())) {
                continue;
            }
            if (query.agentId() != null && !query.agentId().equals(r.agentId() == null ? "" : r.agentId())) {
                continue;
            }
            if (query.projectId() != null && !query.projectId().equals(r.projectId() == null ? "" : r.projectId())) {
                continue;
            }
            if (query.taskId() != null && !query.taskId().equals(r.taskId() == null ? "" : r.taskId())) {
                continue;
            }
            if (query.model() != null && !query.model().equals(r.model())) {
                continue;
            }
            if (query.source() != null && !query.source().equals(r.source())) {
                continue;
            }
            String day = query.grouped(UsageGroup.DAY) ? LocalDate.ofInstant(r.at(), zone).toString() : null;
            String hr = query.grouped(UsageGroup.HOUR) ? hour.format(ZonedDateTime.ofInstant(r.at(), zone)) : null;
            String user = query.grouped(UsageGroup.USER) ? r.user() : null;
            String agent = query.grouped(UsageGroup.AGENT) ? r.agentId() : null;
            String project = query.grouped(UsageGroup.PROJECT) ? r.projectId() : null;
            String task = query.grouped(UsageGroup.TASK) ? r.taskId() : null;
            String source = query.grouped(UsageGroup.SOURCE) ? r.source() : null;
            String step = query.grouped(UsageGroup.STEP) ? r.step() : null;
            List<String> key = Arrays.asList(day, hr, user, agent, project, task, r.model(), source, step);
            groups.computeIfAbsent(key, k -> new Acc(day, hr, user, agent, project, task, r.model(), source, step)).add(r);
        }
        return groups.values().stream().map(Acc::bucket).toList();
    }

    /** Adds rows up for the default {@link #aggregate} read. */
    final class Acc {
        private final String day, hour, user, agentId, projectId, taskId, model, source, step;
        private long input, cacheRead, cacheWrite, cacheWrite1h, output, reasoning;
        private int runs, priced;
        private double cost;
        private Instant lastAt;
        private final Set<String> replies = new LinkedHashSet<>();

        Acc(String day, String hour, String user, String agentId, String projectId, String taskId, String model,
            String source, String step) {
            this.day = day;
            this.hour = hour;
            this.user = user;
            this.agentId = agentId;
            this.projectId = projectId;
            this.taskId = taskId;
            this.model = model;
            this.source = source;
            this.step = step;
        }

        void add(UsageRecord r) {
            input += r.input();
            cacheRead += r.cacheRead();
            cacheWrite += r.cacheWrite();
            cacheWrite1h += r.cacheWrite1h();
            output += r.output();
            reasoning += r.reasoning();
            runs++;
            if (r.costUsd() != null) {
                priced++;
                cost += r.costUsd();
            }
            if ("chat".equals(r.source()) && r.messageId() != null) {
                replies.add(r.messageId());
            }
            if (lastAt == null || r.at().isAfter(lastAt)) {
                lastAt = r.at();
            }
        }

        UsageBucket bucket() {
            return new UsageBucket(day, hour, user, agentId, projectId, taskId, model, source, step, input, cacheRead,
                    cacheWrite, cacheWrite1h, output, reasoning, runs, priced, priced == 0 ? null : cost,
                    replies.size(), lastAt);
        }
    }
}
