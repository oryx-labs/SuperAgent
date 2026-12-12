package com.superagent.platform.connector;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The GitLab address a token is verified on and then only ever sent to: https by default, http when it says so. */
class GitLabSiteTest {

    @Test
    void anAddressComesDownToItsSchemeHostAndPort() {
        assertThat(GitLabSite.normalize(null)).isEqualTo("https://gitlab.com");
        assertThat(GitLabSite.normalize("git.Corp.example/team")).isEqualTo("https://git.corp.example");
        assertThat(GitLabSite.normalize("https://gitlab.example.com:8443/x")).isEqualTo("https://gitlab.example.com:8443");
        // A company GitLab on its own network without a certificate.
        assertThat(GitLabSite.normalize("HTTP://10.1.2.3:8080/")).isEqualTo("http://10.1.2.3:8080");
        assertThatThrownBy(() -> GitLabSite.normalize("ssh://git.corp")).hasMessageContaining("http://");
    }
}
