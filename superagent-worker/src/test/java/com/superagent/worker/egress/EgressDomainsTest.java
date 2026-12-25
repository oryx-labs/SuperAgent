package com.superagent.worker.egress;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Per security domain egress: each domain listed in SUPERAGENT_EGRESS_DOMAINS gets its own policy. */
class EgressDomainsTest {

    @Test
    void domainsAreParsedFromTheWorkersVariableAndUnknownShapesAreSkipped() {
        Map<String, EgressPolicy> d = EgressDomains.parse(
                "acme/alice/task:1=api.example.com,*.foo.com; acme/bob/task:2 = ;bad domain=x; ", "https://cp.example.com",
                false);
        assertThat(d).containsOnlyKeys("acme/alice/task:1", "acme/bob/task:2");
        assertThat(d.get("acme/alice/task:1").allows("api.example.com")).isTrue();
        assertThat(d.get("acme/alice/task:1").allows("other.example.com")).isFalse();
        assertThat(d.get("acme/bob/task:2").allows("other.example.com")).isFalse();
        assertThat(EgressDomains.parse("", "https://cp.example.com", false)).isEmpty();
    }

    @Test
    void onAnEmployeesOwnComputerEveryDomainIsOpen() {
        Map<String, EgressPolicy> d = EgressDomains.parse("acme/alice/session:s1", null, true);
        assertThat(d.get("acme/alice/session:s1").open()).isTrue();
        assertThat(d.get("acme/alice/session:s1").allows("anything.example.com")).isTrue();
    }
}
