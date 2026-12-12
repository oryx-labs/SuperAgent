package com.superagent.storage.jdbc;

import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventDecision;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Round-trips clusters, their decisions and their links through H2 in MySQL mode. */
@ExtendWith(InCompany.class)
class EventClusterStoreTest {

    @Test
    void clustersDecisionsAndLinksRoundTrip() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:clusters-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        MysqlEventClusterStore clusters = new MysqlEventClusterStore(jdbc);
        MysqlEventDecisionStore decisions = new MysqlEventDecisionStore(jdbc);
        MysqlEventLinkStore links = new MysqlEventLinkStore(jdbc);

        Instant now = Instant.now();
        EventCluster cluster = EventCluster.open("user|ada|feishu:c1", EventCluster.USER, "ada", null, "上线了吗", now);
        clusters.save(cluster);
        clusters.save(cluster.touched("m2", now.plusSeconds(30)));

        assertThat(clusters.find("user|ada|feishu:c1")).get().satisfies(found -> {
            assertThat(found.id()).isEqualTo(cluster.id());
            assertThat(found.lastMessageId()).isEqualTo("m2");
        });
        assertThat(clusters.findById(cluster.id())).isPresent();
        assertThat(clusters.byOwner("ada", 10)).hasSize(1);
        assertThat(clusters.byProject("p1", 10)).isEmpty();

        decisions.add(EventDecision.of(cluster.id(), EventDecision.TRIAGE, EventDecision.RECORD, 1.0,
                "rule", EventDecision.BY_RULE, now));
        assertThat(decisions.byCluster(cluster.id(), 10)).singleElement()
                .satisfies(d -> assertThat(d.action()).isEqualTo(EventDecision.RECORD));

        assertThat(links.link(cluster.id(), "message", "m1")).isTrue();
        assertThat(links.link(cluster.id(), "message", "m1")).isFalse();
        assertThat(links.targets(cluster.id(), "message")).containsExactly("m1");
    }
}
