package com.superagent.core.security;

/** How many actions of one system, access and outcome happened in a window. */
public record AgentActionSystemCount(String system, String access, String outcome, int count) {
}
