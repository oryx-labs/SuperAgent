package com.superagent.core.companymcp;

import java.time.Instant;

/**
 * One operation of a company MCP system; in the first version an operation is a tool. {@code key} is the tool name
 * the model sees (unique in the company). {@code paramsSchema} is a JSON Schema object; its {@code x-locations}
 * map says where each field goes (path / query / header / body). {@code responseConfig} holds the result limits
 * (maxBytes). {@code risk} is read / write / destructive.
 */
public record CompanyMcpOperation(String id, String systemId, String key, String name, String description,
                                  String method, String path, String paramsSchema, String responseConfig,
                                  String risk, boolean enabled, String createdBy, String updatedBy,
                                  Instant createdAt, Instant updatedAt) {

    public static final String RISK_READ = "read";
    public static final String RISK_WRITE = "write";
    public static final String RISK_DESTRUCTIVE = "destructive";
}
