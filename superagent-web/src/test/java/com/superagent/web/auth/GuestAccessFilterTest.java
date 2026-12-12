package com.superagent.web.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What an external collaborator may open: their projects and what lives in them, and nothing of the company's own. */
class GuestAccessFilterTest {

    @Test
    void collaboratorsReachTheirProjectsAndNotTheCompany() {
        assertThat(GuestAccessFilter.allowed("/api/v1/projects", "GET")).isTrue();
        assertThat(GuestAccessFilter.allowed("/api/v1/projects/p1/files", "GET")).isTrue();
        assertThat(GuestAccessFilter.allowed("/api/v1/files?project=p1", "GET")).isTrue();
        assertThat(GuestAccessFilter.allowed("/api/v1/agents/a1/chat", "POST")).isTrue();
        assertThat(GuestAccessFilter.allowed("/api/v1/tasks", "GET")).isTrue();

        assertThat(GuestAccessFilter.allowed("/api/v1/org/members", "GET")).isFalse();
        assertThat(GuestAccessFilter.allowed("/api/v1/users", "GET")).isFalse();
        assertThat(GuestAccessFilter.allowed("/api/v1/connectors", "GET")).isFalse();
        assertThat(GuestAccessFilter.allowed("/api/v1/settings/company-status", "GET")).isFalse();
        assertThat(GuestAccessFilter.allowed("/api/v1/settings", "PUT")).isFalse();
        assertThat(GuestAccessFilter.allowed("/api/v1/settings", "GET")).isTrue();
        assertThat(GuestAccessFilter.allowed("/api/v1/automations", "POST")).isFalse();
    }
}
