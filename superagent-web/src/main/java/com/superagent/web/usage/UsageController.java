package com.superagent.web.usage;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.usage.UsageDtos;
import com.superagent.cost.usage.TokenUsageService;
import com.superagent.platform.settings.SettingsService;
import com.superagent.task.TaskService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** Token usage: a task's, the caller's own, and (admins) the company's reports. */
@RestController
public class UsageController {

    private final TokenUsageService usage;
    private final TaskService tasks;
    private final com.superagent.agent.AgentService agents;
    private final SettingsService settings;

    public UsageController(TokenUsageService usage, TaskService tasks, com.superagent.agent.AgentService agents,
                           SettingsService settings) {
        this.usage = usage;
        this.tasks = tasks;
        this.agents = agents;
        this.settings = settings;
    }

    /** What these replies in an agent's chat cost; anyone who can see the agent sees what its replies cost. */
    // A POST: a long conversation's reply ids don't fit in a URL (Tomcat refuses headers over 8 KB).
    @org.springframework.web.bind.annotation.PostMapping(ApiPaths.AGENTS + "/{id}/usage")
    public ApiResponse<java.util.List<UsageDtos.Turn>> replies(@PathVariable String id,
                                                               @org.springframework.web.bind.annotation.RequestBody java.util.List<String> messages,
                                                               Authentication auth) {
        agents.requireViewer(id, auth.getName());
        java.util.List<String> ids = messages.stream().filter(java.util.Objects::nonNull).map(String::strip)
                .filter(s -> !s.isEmpty()).distinct().limit(500).toList();
        return ApiResponse.ok(usage.forReplies(id, ids));
    }

    @GetMapping(ApiPaths.TASKS + "/{id}/usage")
    public ApiResponse<UsageDtos.Task> task(@PathVariable String id, Authentication auth) {
        tasks.status(id, auth.getName()); // only the task's own creator: anyone else gets "not found"
        return ApiResponse.ok(usage.forTask(id));
    }

    /** {@code period}: "month" (this calendar month) or a number of days, today included. */
    @GetMapping(ApiPaths.USAGE)
    public ApiResponse<UsageDtos.Summary> mine(@RequestParam(defaultValue = "month") String period,
                                              @RequestParam(required = false) String tz, Authentication auth) {
        Range r = range(period, null, null, tz);
        return ApiResponse.ok(usage.summary(auth.getName(), r.from(), r.to(), r.zone()));
    }

    @GetMapping(ApiPaths.ADMIN_USAGE)
    public ApiResponse<UsageDtos.Summary> everyone(@RequestParam(defaultValue = "month") String period,
                                                  @RequestParam(required = false) String tz) {
        Range r = range(period, null, null, tz);
        return ApiResponse.ok(usage.summary(null, r.from(), r.to(), r.zone()));
    }

    /** Choices for the usage analytics filters (people, departments, agents, models). */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/options")
    public ApiResponse<UsageDtos.FilterOptions> options() {
        return ApiResponse.ok(usage.filterOptions());
    }

    /** Usage analytics, overview tab. */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/summary")
    public ApiResponse<UsageDtos.Overview> summary(@RequestParam(required = false) String period,
                                                   @RequestParam(required = false) String from,
                                                   @RequestParam(required = false) String to,
                                                   @RequestParam(required = false) String tz,
                                                   @RequestParam(required = false) String user,
                                                   @RequestParam(required = false) String dept,
                                                   @RequestParam(required = false) String agent,
                                                   @RequestParam(required = false) String project,
                                                   @RequestParam(required = false) String task,
                                                   @RequestParam(required = false) String model,
                                                   @RequestParam(required = false) String source) {
        Range r = range(period, from, to, tz);
        return ApiResponse.ok(usage.overview(r.from(), r.to(), r.zone(),
                filter(user, dept, agent, project, task, model, source)));
    }

    /** Usage analytics, by-person / by-department tab. */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/people")
    public ApiResponse<UsageDtos.AnalyticsPeople> people(@RequestParam(required = false) String period,
                                                         @RequestParam(required = false) String from,
                                                         @RequestParam(required = false) String to,
                                                         @RequestParam(required = false) String tz,
                                                         @RequestParam(defaultValue = "user") String group,
                                                         @RequestParam(required = false) String user,
                                                         @RequestParam(required = false) String dept,
                                                         @RequestParam(required = false) String agent,
                                                         @RequestParam(required = false) String project,
                                                         @RequestParam(required = false) String task,
                                                         @RequestParam(required = false) String model,
                                                         @RequestParam(required = false) String source) {
        Range r = range(period, from, to, tz);
        return ApiResponse.ok(usage.peopleAnalytics(r.from(), r.to(), r.zone(), group,
                filter(user, dept, agent, project, task, model, source)));
    }

    /** Usage analytics, by-agent / by-project tab. */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/agents")
    public ApiResponse<UsageDtos.AnalyticsAgents> agents(@RequestParam(required = false) String period,
                                                         @RequestParam(required = false) String from,
                                                         @RequestParam(required = false) String to,
                                                         @RequestParam(required = false) String tz,
                                                         @RequestParam(required = false) String user,
                                                         @RequestParam(required = false) String dept,
                                                         @RequestParam(required = false) String agent,
                                                         @RequestParam(required = false) String project,
                                                         @RequestParam(required = false) String task,
                                                         @RequestParam(required = false) String model,
                                                         @RequestParam(required = false) String source) {
        Range r = range(period, from, to, tz);
        return ApiResponse.ok(usage.agentsAnalytics(r.from(), r.to(), r.zone(),
                filter(user, dept, agent, project, task, model, source)));
    }

    /** Usage analytics, by-task tab: the dearest tasks of the period. */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/tasks")
    public ApiResponse<UsageDtos.AnalyticsTasks> tasks(@RequestParam(required = false) String period,
                                                       @RequestParam(required = false) String from,
                                                       @RequestParam(required = false) String to,
                                                       @RequestParam(required = false) String tz,
                                                       @RequestParam(defaultValue = "20") int limit,
                                                       @RequestParam(required = false) String user,
                                                       @RequestParam(required = false) String dept,
                                                       @RequestParam(required = false) String agent,
                                                       @RequestParam(required = false) String project,
                                                       @RequestParam(required = false) String task,
                                                       @RequestParam(required = false) String model,
                                                       @RequestParam(required = false) String source) {
        Range r = range(period, from, to, tz);
        return ApiResponse.ok(usage.tasksAnalytics(r.from(), r.to(), r.zone(),
                filter(user, dept, agent, project, task, model, source), limit));
    }

    /** Usage analytics, by-model tab (with the tier roll-up). */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/models")
    public ApiResponse<UsageDtos.AnalyticsModels> models(@RequestParam(required = false) String period,
                                                         @RequestParam(required = false) String from,
                                                         @RequestParam(required = false) String to,
                                                         @RequestParam(required = false) String tz,
                                                         @RequestParam(required = false) String user,
                                                         @RequestParam(required = false) String dept,
                                                         @RequestParam(required = false) String agent,
                                                         @RequestParam(required = false) String project,
                                                         @RequestParam(required = false) String task,
                                                         @RequestParam(required = false) String model,
                                                         @RequestParam(required = false) String source) {
        Range r = range(period, from, to, tz);
        return ApiResponse.ok(usage.modelsAnalytics(r.from(), r.to(), r.zone(),
                filter(user, dept, agent, project, task, model, source)));
    }

    /** Usage analytics, detail tab: one page of the period's rows, newest first. */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/detail")
    public ApiResponse<UsageDtos.RowPage> detail(@RequestParam(required = false) String period,
                                                 @RequestParam(required = false) String from,
                                                 @RequestParam(required = false) String to,
                                                 @RequestParam(required = false) String tz,
                                                 @RequestParam(defaultValue = "1") int page,
                                                 @RequestParam(defaultValue = "50") int size,
                                                 @RequestParam(required = false) String user,
                                                 @RequestParam(required = false) String dept,
                                                 @RequestParam(required = false) String agent,
                                                 @RequestParam(required = false) String project,
                                                 @RequestParam(required = false) String task,
                                                 @RequestParam(required = false) String model,
                                                 @RequestParam(required = false) String source) {
        Range r = range(period, from, to, tz);
        return ApiResponse.ok(usage.detail(r.from(), r.to(), r.zone(),
                filter(user, dept, agent, project, task, model, source), page, size));
    }

    /** Every record of the period as CSV: the caller's own. */
    @GetMapping(ApiPaths.USAGE + "/export")
    public org.springframework.http.ResponseEntity<byte[]> exportMine(@RequestParam(defaultValue = "month") String period,
                                                                      @RequestParam(required = false) String tz, Authentication auth) {
        return csv(auth.getName(), period, tz);
    }

    /** …everyone's (admins). */
    @GetMapping(ApiPaths.ADMIN_USAGE + "/export")
    public org.springframework.http.ResponseEntity<byte[]> exportAll(@RequestParam(required = false) String period,
                                                                     @RequestParam(required = false) String from,
                                                                     @RequestParam(required = false) String to,
                                                                     @RequestParam(required = false) String tz,
                                                                     @RequestParam(required = false) String user,
                                                                     @RequestParam(required = false) String dept,
                                                                     @RequestParam(required = false) String agent,
                                                                     @RequestParam(required = false) String project,
                                                                     @RequestParam(required = false) String task,
                                                                     @RequestParam(required = false) String model,
                                                                     @RequestParam(required = false) String source,
                                                                     Authentication auth) {
        Range r = range(period == null ? "month" : period, from, to, tz);
        String body = usage.exportCsv(r.from(), r.to(), r.zone(),
                filter(user, dept, agent, project, task, model, source));
        return csvResponse(body, LocalDate.now(r.zone()));
    }

    private org.springframework.http.ResponseEntity<byte[]> csv(String user, String period, String tz) {
        Range r = range(period, null, null, tz);
        String body = usage.exportCsv(user, r.from(), r.to(), r.zone());
        return csvResponse(body, LocalDate.now(r.zone()));
    }

    private org.springframework.http.ResponseEntity<byte[]> csvResponse(String body, LocalDate day) {
        String name = "usage-" + day + ".csv";
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(org.springframework.http.MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private ZoneId zone(String tz) {
        return settings == null ? parseZone(tz) : settings.reportingZone(tz);
    }

    private static ZoneId parseZone(String tz) {
        try {
            return tz == null || tz.isBlank() ? ZoneId.systemDefault() : ZoneId.of(tz);
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private record Range(Instant from, Instant to, ZoneId zone) {
    }

    /** {@code from}/{@code to} (ISO-8601 or epoch millis) when given, else {@code period} back from now. */
    private Range range(String period, String from, String to, String tz) {
        ZoneId zone = zone(tz);
        Instant end = parseTime(to);
        Instant start = parseTime(from);
        String p = period == null || period.isBlank() ? "month" : period.strip();
        LocalDate today = LocalDate.now(zone);
        if (start == null) {
            switch (p) {
                case "today" -> start = today.atStartOfDay(zone).toInstant();
                case "yesterday" -> {
                    start = today.minusDays(1).atStartOfDay(zone).toInstant();
                    if (end == null) {
                        end = today.atStartOfDay(zone).toInstant();
                    }
                }
                case "lastmonth" -> {
                    LocalDate first = today.withDayOfMonth(1).minusMonths(1);
                    start = first.atStartOfDay(zone).toInstant();
                    if (end == null) {
                        end = today.withDayOfMonth(1).atStartOfDay(zone).toInstant();
                    }
                }
                default -> start = start(p, zone);
            }
        }
        if (end == null) {
            end = Instant.now().plus(1, ChronoUnit.MINUTES);
        }
        return new Range(start, end, zone);
    }

    private static Instant parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        try {
            return Instant.parse(v);
        } catch (RuntimeException ignored) {
            // try epoch millis
        }
        try {
            return Instant.ofEpochMilli(Long.parseLong(v));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("时间需要是 ISO-8601 或毫秒时间戳：" + value);
        }
    }

    /** In the company's (else the viewer's) time zone: this month from its first day, or the last N days. */
    private static Instant start(String period, ZoneId zone) {
        LocalDate today = LocalDate.now(zone);
        LocalDate start;
        if ("month".equals(period)) {
            start = today.withDayOfMonth(1);
        } else {
            int days;
            try {
                days = Integer.parseInt(period);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("period is \"month\" or a number of days: " + period);
            }
            start = today.minusDays(Math.max(1, Math.min(days, 366)) - 1L);
        }
        return start.atStartOfDay(zone).toInstant();
    }

    private static UsageDtos.Filter filter(String user, String dept, String agent, String project, String task,
                                           String model, String source) {
        return new UsageDtos.Filter(none(user), none(dept), none(agent), none(project), none(task), none(model),
                none(source));
    }

    /** A filter value: blank = any; {@code __none__} = rows without that id (null in the database). */
    private static String none(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return "__none__".equals(value) ? "" : value.strip();
    }
}
