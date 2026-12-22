package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Call-rate limits for company MCP tools (docs/superagent-company-mcp.html §5.9, §8): per employee, per tool and per
 * system for the company, in a sliding window, so a looping agent can't hammer an internal system. Limits come from
 * the system's {@code configJson.rateLimit} ({@code perUser}, {@code perTool}, {@code perCompany}, {@code windowSeconds};
 * 0 turns one off), falling back to the deployment defaults. In memory: the limits protect this server's outbound
 * calls and reset on restart.
 */
@Component
public class CompanyMcpRateLimiter {

    private final Map<String, Deque<Long>> windows = new HashMap<>();

    @Value("${superagent.company-mcp.rate-limit.per-user-per-minute:120}")
    private long perUser = 120;
    @Value("${superagent.company-mcp.rate-limit.per-tool-per-minute:60}")
    private long perTool = 60;
    @Value("${superagent.company-mcp.rate-limit.per-company-per-minute:600}")
    private long perCompany = 600;
    @Value("${superagent.company-mcp.rate-limit.window-seconds:60}")
    private long windowSeconds = 60;

    record Limits(long perUser, long perTool, long perCompany, long windowSeconds) {
    }

    /**
     * Counts one call against the limits; null when it may go out, otherwise why it was refused (nothing is counted
     * when refused).
     */
    public String acquire(String companyId, String systemId, String operationId, String tool, String userId,
                          JsonNode cfg) {
        Limits l = limits(cfg);
        if (l.perUser() <= 0 && l.perTool() <= 0 && l.perCompany() <= 0) {
            return null;
        }
        long now = System.currentTimeMillis();
        long windowMs = l.windowSeconds() * 1000L;
        String userKey = l.perUser() > 0 && userId != null && !userId.isBlank()
                ? companyId + "|user|" + systemId + "|" + userId : null;
        String toolKey = l.perTool() > 0 ? companyId + "|tool|" + systemId + "|" + operationId : null;
        String companyKey = l.perCompany() > 0 ? companyId + "|company|" + systemId : null;
        synchronized (this) {
            if (userKey != null && count(userKey, now, windowMs) >= l.perUser()) {
                return "调用太频繁：你在 " + l.windowSeconds() + " 秒内对这个系统的调用已达上限（" + l.perUser()
                        + " 次），请稍后再试";
            }
            if (toolKey != null && count(toolKey, now, windowMs) >= l.perTool()) {
                return "调用太频繁：工具 " + tool + " 在 " + l.windowSeconds() + " 秒内已被调用 " + l.perTool()
                        + " 次，请稍后再试";
            }
            if (companyKey != null && count(companyKey, now, windowMs) >= l.perCompany()) {
                return "调用太频繁：公司对这个系统的调用在 " + l.windowSeconds() + " 秒内已达上限（" + l.perCompany()
                        + " 次），请稍后再试";
            }
            if (userKey != null) {
                add(userKey, now, windowMs);
            }
            if (toolKey != null) {
                add(toolKey, now, windowMs);
            }
            if (companyKey != null) {
                add(companyKey, now, windowMs);
            }
        }
        return null;
    }

    private Limits limits(JsonNode cfg) {
        JsonNode rl = cfg == null ? null : cfg.path("rateLimit");
        long window = rl != null && rl.path("windowSeconds").asLong(0) > 0 ? rl.path("windowSeconds").asLong()
                : windowSeconds;
        long user = rl != null && rl.has("perUser") ? rl.path("perUser").asLong(0) : perUser;
        long tool = rl != null && rl.has("perTool") ? rl.path("perTool").asLong(0) : perTool;
        long company = rl != null && rl.has("perCompany") ? rl.path("perCompany").asLong(0) : perCompany;
        return new Limits(Math.max(0, user), Math.max(0, tool), Math.max(0, company), Math.max(1, window));
    }

    private int count(String key, long now, long windowMs) {
        Deque<Long> q = windows.get(key);
        if (q == null) {
            return 0;
        }
        prune(q, now, windowMs);
        if (q.isEmpty()) {
            windows.remove(key);
        }
        return q.size();
    }

    private void add(String key, long now, long windowMs) {
        Deque<Long> q = windows.get(key);
        if (q == null) {
            q = new ArrayDeque<>();
            windows.put(key, q);
        } else {
            prune(q, now, windowMs);
        }
        q.addLast(now);
    }

    private static void prune(Deque<Long> q, long now, long windowMs) {
        while (!q.isEmpty() && now - q.peekFirst() >= windowMs) {
            q.pollFirst();
        }
    }
}
