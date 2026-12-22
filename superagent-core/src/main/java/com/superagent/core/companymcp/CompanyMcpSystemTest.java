package com.superagent.core.companymcp;

import java.time.Instant;

/** The latest "测试连接" of a company MCP system: whether it answered, how, how long it took, and who ran it. */
public record CompanyMcpSystemTest(String systemId, boolean ok, Integer httpStatus, String message, long durationMs,
                                   String testedBy, Instant testedAt) {
}
