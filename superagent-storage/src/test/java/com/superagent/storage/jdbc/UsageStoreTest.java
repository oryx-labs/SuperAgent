package com.superagent.storage.jdbc;

import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.usage.UsageAggregateQuery;
import com.superagent.core.usage.UsageBucket;
import com.superagent.core.usage.UsageGroup;
import com.superagent.core.usage.UsageRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(InCompany.class)
class UsageStoreTest {

    @Test
    void keepsUsageByTaskAndByPersonOverTime() {
        JdbcUsageStore store = new JdbcUsageStore(PgTestDb.fresh("usage"), null);
        Instant t = Instant.parse("2026-11-07T00:00:00Z");
        store.save(new UsageRecord("a", t, "ada", "task", "dev", "t1", "s1", "claude", "opus", 100, 2000, 300, 0, 50, 10,
                2400, 0.12, 0.13, null, "p1", null, 0, 0, 0, null));
        store.save(new UsageRecord("b", t.plusSeconds(60), "ada", "chat", "dev", null, "s2", "codex", "gpt", 10, 0, 0, 0, 5, 0,
                10, null, null, null, "p1", null, 0, 0, 0, null));
        store.save(new UsageRecord("c", t.plusSeconds(120), "bob", "task", null, "t2", null, "claude", "haiku", 1, 0, 0, 0, 1, 0,
                1, 0.0, null, null, null, null, 0, 0, 0, null));

        assertThat(store.forTask("t1")).singleElement().satisfies(r -> {
            assertThat(r.total()).isEqualTo(2450);
            assertThat(r.costUsd()).isEqualTo(0.12);
            assertThat(r.projectId()).isEqualTo("p1");
        });
        assertThat(store.between("ada", t, t.plusSeconds(3600))).extracting(UsageRecord::id).containsExactly("a", "b");
        assertThat(store.between(null, t.plusSeconds(1), t.plusSeconds(3600))).extracting(UsageRecord::id)
                .containsExactly("b", "c");
        assertThat(store.between("ada", t, t.plusSeconds(3600)).get(1).costUsd()).isNull();

        assertThat(store.latestChatTurn("s2").id()).isEqualTo("b");
        assertThat(store.latestChatTurn("s2").contextTokens()).isEqualTo(10);
        assertThat(store.latestChatTurn("s1")).isNull(); // a task's record isn't a chat turn

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.latestChatTurn("s2")).isNull();
            assertThat(store.forTask("t1")).isEmpty();
            assertThat(store.between(null, t, t.plusSeconds(3600))).isEmpty();
        });
    }

    @Test
    void readPathDedupsDuplicateIdsKeepingTheLatest() {
        JdbcTemplate jdbc = PgTestDb.fresh("usage-dedup");
        // ClickHouse appends on replay; without the primary key the same row can be here twice.
        jdbc.execute("ALTER TABLE token_usage DROP CONSTRAINT token_usage_pkey");
        JdbcUsageStore store = new JdbcUsageStore(jdbc, null);
        Instant t = Instant.parse("2026-11-29T08:00:00Z");
        store.save(new UsageRecord("same", t, "ada", "task", "dev", "t-dedup", "s1",
                "deepseek", "m", 10, 0, 0, 0, 1, 0, 10, null, null, null, null, null, 0, 0, 0, null, "run-a"));
        store.save(new UsageRecord("same", t.plusSeconds(5), "ada", "task", "dev", "t-dedup", "s1",
                "deepseek", "m", 10, 0, 0, 0, 5, 0, 15, null, null, null, null, null, 0, 0, 0, null, "run-a"));
        store.save(new UsageRecord("other", t.plusSeconds(1), "ada", "task", "dev", "t-dedup", "s2",
                "deepseek", "m", 2, 0, 0, 0, 1, 0, 3, null, null, null, null, null, 0, 0, 0, null, "run-b"));

        assertThat(store.forTask("t-dedup")).extracting(UsageRecord::id).containsExactlyInAnyOrder("same", "other");
        assertThat(store.forTask("t-dedup").stream().mapToLong(UsageRecord::total).sum()).isEqualTo(15 + 3);
        assertThat(store.between("ada", t.minusSeconds(1), t.plusSeconds(3600))
                .stream().filter(r -> "same".equals(r.id())).findFirst()).hasValueSatisfying(r -> {
            assertThat(r.output()).isEqualTo(5);
            assertThat(r.total()).isEqualTo(15);
        });
        TenantContext.run(InCompany.OTHER, () -> assertThat(store.forTask("t-dedup")).isEmpty());
    }

    @Test
    void keepsWhereARunCameFromAndCanCorrectARecord() {
        JdbcUsageStore store = new JdbcUsageStore(PgTestDb.fresh("usage-run"), null);
        Instant t = Instant.parse("2026-11-28T00:00:00Z");
        store.save(new UsageRecord("a", t, "ada", "chat", "dev", null, "s1", "claude", "opus", 10, 900, 0, 0, 50, 0, 400, 0.5,
                null, "m1", "p1", null, 12, 9, 65_000, "stopped", "managed-run-9"));
        store.save(new UsageRecord("b", t, "ada", "task", "dev", "t1", null, "claude", "opus", 1, 0, 0, 0, 1, 0, 0, 0.1,
                null, "turn-1", "p1", "develop", 3, 2, 1000, "ok"));
        // Run on an employee's own computer, on its CLI's own sign-in (Qoder: in credits): kept as such.
        store.save(new UsageRecord("r2", t, "bob", "task", null, "t1", null, "qoder", "auto",
                0, 0, 0, 0, 0, 0, 0, 0.1, null, null, null, null, 0, 0, 0, "ok", null, UsageRecord.LOCAL, 1.25));

        assertThat(store.forMessages(java.util.List.of("m1", "nope"))).singleElement().satisfies(r -> {
            assertThat(r.projectId()).isEqualTo("p1");
            assertThat(r.requests()).isEqualTo(12);
            assertThat(r.toolCalls()).isEqualTo(9);
            assertThat(r.durationMs()).isEqualTo(65_000);
            assertThat(r.outcome()).isEqualTo("stopped");
            assertThat(r.runId()).isEqualTo("managed-run-9");
        });
        assertThat(store.forTask("t1").get(0).step()).isEqualTo("develop");
        assertThat(store.between("bob", t, t.plusSeconds(1))).singleElement().satisfies(r -> {
            assertThat(r.localAccount()).isTrue();
            assertThat(r.credits()).isEqualTo(1.25);
        });
        assertThat(store.between("ada", t, t.plusSeconds(1)).get(0).localAccount()).isFalse();

        UsageRecord a = store.forMessages(java.util.List.of("m1")).get(0);
        store.correct(new UsageRecord(a.id(), a.at(), a.user(), a.source(), a.agentId(), a.taskId(), a.sessionId(), a.cli(),
                a.model(), 1, 100, 0, 0, 5, 0, a.contextTokens(), 0.05, null, a.messageId(), a.projectId(), a.step(),
                a.requests(), a.toolCalls(), a.durationMs(), a.outcome()));
        assertThat(store.forMessages(java.util.List.of("m1")).get(0).cacheRead()).isEqualTo(100);
        TenantContext.run(InCompany.OTHER, () -> assertThat(store.forMessages(java.util.List.of("m1"))).isEmpty());
    }

    @Test
    void addsUsageUpByGroupAndDedupesGatewayRowsInSql() {
        JdbcTemplate jdbc = PgTestDb.fresh("usage-agg");
        jdbc.execute("ALTER TABLE token_usage DROP CONSTRAINT token_usage_pkey"); // duplicates as ClickHouse replays them
        JdbcUsageStore store = new JdbcUsageStore(jdbc, null);
        // 2026-12-20 23:30 UTC is already the 21st in Shanghai.
        Instant t = Instant.parse("2026-12-20T23:30:00Z");
        store.save(new UsageRecord("a1", t, "ada", "chat", "ag1", null, "s1", "claude", "opus", 100, 0, 0, 0, 10, 0, 100,
                0.5, null, "m1", null, null, 0, 0, 0, null, "run-1"));
        store.save(new UsageRecord("g1", t.plusSeconds(1), "ada", "gateway", "ag1", null, "s1", "claude", "opus", 100, 0,
                0, 0, 10, 0, 100, 0.25, null, "m1", null, null, 0, 0, 0, null, "run-1"));
        store.save(new UsageRecord("a2", t.plusSeconds(2), "bob", "task", "ag2", "t1", "s2", "claude", "haiku", 50, 0, 0,
                0, 5, 0, 50, 0.1, null, null, "p1", "develop", 0, 0, 0, null, "run-2"));
        store.save(new UsageRecord("a2", t.plusSeconds(9), "bob", "task", "ag2", "t1", "s2", "claude", "haiku", 50, 0, 0,
                0, 7, 0, 57, 0.1, null, null, "p1", "develop", 0, 0, 0, null, "run-2"));

        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Shanghai");
        // LEGACY: the gateway row is left out; duplicate ids keep the latest row (output 7).
        List<UsageBucket> byUser = store.aggregate(new UsageAggregateQuery(t.minusSeconds(60), t.plusSeconds(60),
                GatewayReportMode.LEGACY, zone, java.util.Set.of(UsageGroup.USER, UsageGroup.DAY),
                null, null, null, null, null, null));
        assertThat(byUser).hasSize(2);
        assertThat(byUser).anySatisfy(b -> {
            assertThat(b.user()).isEqualTo("ada");
            assertThat(b.day()).isEqualTo("2026-12-21");
            assertThat(b.output()).isEqualTo(10);
            assertThat(b.costUsd()).isEqualTo(0.5);
            assertThat(b.chatReplies()).isEqualTo(1);
            assertThat(b.model()).isEqualTo("opus");
        });
        assertThat(byUser).anySatisfy(b -> {
            assertThat(b.user()).isEqualTo("bob");
            assertThat(b.output()).isEqualTo(7);
            assertThat(b.runs()).isEqualTo(1);
        });
        // GATEWAY_PRIMARY: run-1 is read from its gateway row only; run-2 keeps the CLI row.
        List<UsageBucket> primary = store.aggregate(new UsageAggregateQuery(t.minusSeconds(60), t.plusSeconds(60),
                GatewayReportMode.GATEWAY_PRIMARY, zone, java.util.Set.of(), null, null, null, null, null, null));
        assertThat(primary).extracting(UsageBucket::costUsd).containsExactlyInAnyOrder(0.25, 0.1);
        assertThat(primary.stream().mapToLong(UsageBucket::output).sum()).isEqualTo(17);
        // Filters: empty agentId means "no agent"; a named model narrows it.
        List<UsageBucket> filtered = store.aggregate(new UsageAggregateQuery(t.minusSeconds(60), t.plusSeconds(60),
                GatewayReportMode.LEGACY, zone, java.util.Set.of(), null, "ag2", null, null, "haiku", null));
        assertThat(filtered).singleElement().satisfies(b -> assertThat(b.total()).isEqualTo(57));
        assertThat(store.aggregate(new UsageAggregateQuery(t.minusSeconds(60), t.plusSeconds(60),
                GatewayReportMode.LEGACY, zone, java.util.Set.of(), null, "", null, null, null, null))).isEmpty();
    }

    @Test
    void clickHouseSkipsAlterWhenColumnAlreadyPresent() {
        JdbcTemplate jdbc = org.mockito.Mockito.mock(JdbcTemplate.class);
        for (String column : java.util.List.of("context_tokens", "message_id", "project_id", "step", "requests",
                "tool_calls", "duration_ms", "outcome", "run_id", "account", "credits")) {
            org.mockito.Mockito.when(jdbc.queryForObject(
                    org.mockito.ArgumentMatchers.contains("system.columns"),
                    org.mockito.ArgumentMatchers.eq(Integer.class),
                    org.mockito.ArgumentMatchers.eq(column))).thenReturn(1);
        }

        new JdbcUsageStore(jdbc, JdbcUsageStore.CLICKHOUSE_DDL);

        org.mockito.Mockito.verify(jdbc, org.mockito.Mockito.never()).execute(
                org.mockito.ArgumentMatchers.contains("ADD COLUMN"));
    }

    @Test
    void clickHouseAlterFailureWhenColumnMissingIsNotSwallowed() {
        JdbcTemplate jdbc = org.mockito.Mockito.mock(JdbcTemplate.class);
        org.mockito.Mockito.when(jdbc.queryForObject(
                org.mockito.ArgumentMatchers.contains("system.columns"),
                org.mockito.ArgumentMatchers.eq(Integer.class),
                org.mockito.ArgumentMatchers.eq("project_id"))).thenReturn(0);
        org.mockito.Mockito.doThrow(new org.springframework.jdbc.BadSqlGrammarException("alter", "ADD COLUMN",
                        new java.sql.SQLException("Not enough privileges", "42000", 497)))
                .when(jdbc).execute(org.mockito.ArgumentMatchers.contains("ADD COLUMN"));

        assertThatThrownBy(() -> new JdbcUsageStore(jdbc, JdbcUsageStore.CLICKHOUSE_DDL))
                .isInstanceOf(org.springframework.jdbc.BadSqlGrammarException.class);
    }
}
