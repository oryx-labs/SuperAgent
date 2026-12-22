package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.companymcp.CompanyMcpSystem;

import java.util.Locale;

/**
 * Protocol of a company MCP system (docs/superagent-company-mcp.html §16.3): {@code http} (default), {@code grpc} or
 * {@code sql} (read-only database). Chosen by {@code configJson.protocol}, or inferred from the {@code grpc} /
 * {@code database} settings block when the protocol is not stated.
 */
final class CompanyMcpProtocols {

    static final String HTTP = "http";
    static final String GRPC = "grpc";
    static final String SQL = "sql";
    private static final ObjectMapper JSON = new ObjectMapper();

    private CompanyMcpProtocols() {
    }

    static String of(CompanyMcpSystem system) {
        return of(system == null ? null : system.configJson());
    }

    static String of(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return HTTP;
        }
        try {
            JsonNode node = JSON.readTree(configJson);
            if (node == null || !node.isObject()) {
                return HTTP;
            }
            String explicit = node.path("protocol").asText("").strip().toLowerCase(Locale.ROOT);
            if (!explicit.isEmpty()) {
                return explicit;
            }
            if (node.path("grpc").isObject()) {
                return GRPC;
            }
            if (node.path("database").isObject()) {
                return SQL;
            }
        } catch (Exception e) {
            // an unreadable config is refused when it is saved; here HTTP is the default
        }
        return HTTP;
    }

    static boolean known(String protocol) {
        return HTTP.equals(protocol) || GRPC.equals(protocol) || SQL.equals(protocol);
    }
}
