package com.superagent.web.insight;

import com.superagent.api.ApiResponse;
import com.superagent.api.insight.InsightDtos;
import com.superagent.insight.DashboardService;
import com.superagent.insight.SecurityService;
import com.superagent.platform.settings.SettingsService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** Admin dashboard and security analytics (admin-only: see SecurityConfig). */
@RestController
public class InsightController {

    private final DashboardService dashboard;
    private final SecurityService security;
    private final SettingsService settings;

    public InsightController(DashboardService dashboard, SecurityService security, SettingsService settings) {
        this.dashboard = dashboard;
        this.security = security;
        this.settings = settings;
    }

    @GetMapping("/api/v1/admin/dashboard")
    public ApiResponse<InsightDtos.Dashboard> dashboard(@RequestParam(required = false) String period,
                                                        @RequestParam(required = false) String from,
                                                        @RequestParam(required = false) String to,
                                                        @RequestParam(required = false) String tz,
                                                        Authentication auth) {
        requireAdmin(auth);
        Range r = range(period, from, to, tz, "3");
        return ApiResponse.ok(dashboard.dashboard(r.from(), r.to()));
    }

    /** Behavior overview: one row per agent for the period. */
    @GetMapping("/api/v1/admin/security/agents")
    public ApiResponse<InsightDtos.SecurityAgents> agents(@RequestParam(required = false) String period,
                                                          @RequestParam(required = false) String from,
                                                          @RequestParam(required = false) String to,
                                                          @RequestParam(required = false) String tz,
                                                          @RequestParam(required = false) String user,
                                                          @RequestParam(required = false) String agent,
                                                          Authentication auth) {
        requireAdmin(auth);
        Range r = range(period, from, to, tz, "today");
        return ApiResponse.ok(security.agents(r.from(), r.to(), blank(user), blank(agent)));
    }

    /** External operations and refusals, newest first, one page at a time. */
    @GetMapping("/api/v1/admin/security/actions")
    public ApiResponse<InsightDtos.SecurityActions> actions(@RequestParam(required = false) String period,
                                                            @RequestParam(required = false) String from,
                                                            @RequestParam(required = false) String to,
                                                            @RequestParam(required = false) String tz,
                                                            @RequestParam(required = false) String user,
                                                            @RequestParam(required = false) String agent,
                                                            @RequestParam(required = false) String system,
                                                            @RequestParam(required = false) String outcome,
                                                            @RequestParam(required = false) String access,
                                                            @RequestParam(required = false) String tool,
                                                            @RequestParam(defaultValue = "1") int page,
                                                            @RequestParam(defaultValue = "50") int size,
                                                            Authentication auth) {
        requireAdmin(auth);
        Range r = range(period, from, to, tz, "today");
        return ApiResponse.ok(security.actions(r.from(), r.to(), blank(user), blank(agent), blank(system),
                blank(outcome), blank(access), blank(tool), page, size));
    }

    /** Proxy confirmations and tasks handed to their owner. */
    @GetMapping("/api/v1/admin/security/confirmations")
    public ApiResponse<InsightDtos.Confirmations> confirmations(@RequestParam(required = false) String period,
                                                                @RequestParam(required = false) String from,
                                                                @RequestParam(required = false) String to,
                                                                @RequestParam(required = false) String tz,
                                                                Authentication auth) {
        requireAdmin(auth);
        Range r = range(period, from, to, tz, "today");
        return ApiResponse.ok(security.confirmations(r.from(), r.to()));
    }

    @GetMapping("/api/v1/admin/security/agents/{id}")
    public ApiResponse<InsightDtos.AgentProfile> profile(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(security.profile(id));
    }

    @PostMapping("/api/v1/admin/security/agents/{id}/suspend")
    public ApiResponse<InsightDtos.AgentProfile> suspend(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(security.suspend(id, auth.getName()));
    }

    /** Admin-only, whatever the URL rules say: these views read every person's and agent's activity. */
    private static void requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_OWNER".equals(a.getAuthority()));
        if (!admin) {
            throw new AccessDeniedException("需要管理员权限");
        }
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.strip();
    }

    private record Range(Instant from, Instant to) {
    }

    private Range range(String period, String from, String to, String tz, String fallbackPeriod) {
        ZoneId zone = settings == null ? ZoneId.systemDefault() : settings.reportingZone(tz);
        Instant end = parse(to);
        if (end == null) {
            end = Instant.now().plus(1, ChronoUnit.MINUTES);
        }
        Instant start = parse(from);
        if (start == null) {
            String p = period == null || period.isBlank() ? fallbackPeriod : period.strip();
            LocalDate today = LocalDate.now(zone);
            if ("today".equals(p)) {
                start = today.atStartOfDay(zone).toInstant();
            } else if ("yesterday".equals(p)) {
                start = today.minusDays(1).atStartOfDay(zone).toInstant();
                if (parse(to) == null) {
                    end = today.atStartOfDay(zone).toInstant();
                }
            } else if ("month".equals(p)) {
                start = today.withDayOfMonth(1).atStartOfDay(zone).toInstant();
            } else if ("lastmonth".equals(p)) {
                start = today.withDayOfMonth(1).minusMonths(1).atStartOfDay(zone).toInstant();
                if (parse(to) == null) {
                    end = today.withDayOfMonth(1).atStartOfDay(zone).toInstant();
                }
            } else {
                int days;
                try {
                    days = Integer.parseInt(p);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("period 需要是 today / yesterday / month 或天数：" + p);
                }
                start = today.minusDays(Math.max(1, Math.min(days, 366)) - 1L).atStartOfDay(zone).toInstant();
            }
        }
        return new Range(start, end);
    }

    private static Instant parse(String value) {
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
}
