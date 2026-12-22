package com.superagent.companymcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.core.companymcp.CompanyMcpConfirmation;
import com.superagent.core.companymcp.CompanyMcpConfirmationStore;
import com.superagent.core.companymcp.CompanyMcpOperation;
import com.superagent.core.companymcp.CompanyMcpOperationStore;
import com.superagent.core.companymcp.CompanyMcpSystem;
import com.superagent.core.companymcp.CompanyMcpSystemStore;
import com.superagent.core.error.ConflictException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.tenant.TenantContext;
import com.superagent.runtime.mcp.McpGrants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The cards for write / destructive calls: who sees them, who may decide them, and what a decision means. */
class CompanyMcpConfirmationsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private static final class Systems implements CompanyMcpSystemStore {
        final Map<String, CompanyMcpSystem> rows = new LinkedHashMap<>();
        @Override public List<CompanyMcpSystem> list() { return List.copyOf(rows.values()); }
        @Override public Optional<CompanyMcpSystem> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public CompanyMcpSystem save(CompanyMcpSystem s) { rows.put(s.id(), s); return s; }
        @Override public void delete(String id) { rows.remove(id); }
    }

    private static final class Operations implements CompanyMcpOperationStore {
        final Map<String, CompanyMcpOperation> rows = new LinkedHashMap<>();
        @Override public List<CompanyMcpOperation> list() { return List.copyOf(rows.values()); }
        @Override public List<CompanyMcpOperation> ofSystem(String systemId) {
            return rows.values().stream().filter(o -> o.systemId().equals(systemId)).toList();
        }
        @Override public Optional<CompanyMcpOperation> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<CompanyMcpOperation> findByKey(String key) {
            return rows.values().stream().filter(o -> o.key().equals(key)).findFirst();
        }
        @Override public CompanyMcpOperation save(CompanyMcpOperation o) { rows.put(o.id(), o); return o; }
        @Override public void delete(String id) { rows.remove(id); }
    }

    private static final class Store implements CompanyMcpConfirmationStore {
        final Map<String, CompanyMcpConfirmation> rows = new ConcurrentHashMap<>();
        @Override public void save(CompanyMcpConfirmation c) { rows.put(c.id(), c); }
        @Override public Optional<CompanyMcpConfirmation> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public Optional<CompanyMcpConfirmation> findLatest(String scopeKey, String operationId, String argsHash,
                                                                    String requester) {
            return rows.values().stream()
                    .filter(c -> c.scopeKey().equals(scopeKey) && c.operationId().equals(operationId)
                            && c.argsHash().equals(argsHash) && c.requester().equals(requester))
                    .max(Comparator.comparing(CompanyMcpConfirmation::createdAt));
        }
        @Override public List<CompanyMcpConfirmation> pending(String requester, String agentId, String taskId,
                                                              Instant now, int limit) {
            return rows.values().stream()
                    .filter(c -> c.requester().equals(requester) && c.status() == CompanyMcpConfirmation.Status.PENDING
                            && !c.expired(now))
                    .filter(c -> (agentId == null || agentId.equals(c.agentId()))
                            && (taskId == null || taskId.equals(c.taskId())))
                    .sorted(Comparator.comparing(CompanyMcpConfirmation::createdAt))
                    .limit(limit).toList();
        }
        @Override public synchronized boolean decide(String id, CompanyMcpConfirmation.Status status, String decidedBy,
                                                    Instant decidedAt, Instant expiresAt) {
            CompanyMcpConfirmation c = rows.get(id);
            if (c == null || c.status() != CompanyMcpConfirmation.Status.PENDING) return false;
            rows.put(id, c.withStatus(status, decidedBy, decidedAt, expiresAt));
            return true;
        }
    }

    private final Systems systems = new Systems();
    private final Operations operations = new Operations();
    private final Store store = new Store();
    private CompanyMcpConfirmations confirmations;

    @BeforeEach
    void setUp() {
        TenantContext.set("acme");
        confirmations = new CompanyMcpConfirmations(store, systems, operations);
        confirmations.setTimings(30, 300, 5);
        systems.save(new CompanyMcpSystem("s1", "工单", null, null, "https://tickets.example", "NONE", null, null,
                true, "root", "root", NOW, NOW));
        operations.save(new CompanyMcpOperation("o2", "s1", "ticket_update", "更新工单", "说明", "POST",
                "/tickets/{id}", "{}", null, "write", true, "root", "root", NOW, NOW));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private static McpGrants.Grant chat(String sessionId, String messageId) {
        return new McpGrants.Grant("tok-" + Math.random(), McpGrants.Kind.CHAT, "u1", null, "a1", sessionId, messageId, null);
    }

    private CompanyMcpConfirmation awaiting(McpGrants.Grant grant) throws Exception {
        var args = JSON.readTree("{\"id\":\"1\"}");
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        pool.submit(() -> TenantContext.call("acme", () -> confirmations.require(grant, systems.rows.get("s1"),
                operations.rows.get("o2"), args)));
        pool.shutdown();
        long until = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < until) {
            var p = store.rows.values().stream()
                    .filter(c -> c.status() == CompanyMcpConfirmation.Status.PENDING).findFirst();
            if (p.isPresent()) {
                assertThat(pool.awaitTermination(50, java.util.concurrent.TimeUnit.MILLISECONDS)).isFalse(); // still waiting
                return p.get();
            }
            Thread.sleep(5);
        }
        throw new AssertionError("no pending confirmation");
    }

    @Test
    void aWriteCallRaisesOneCardPerArgumentsAndOnlyItsRequesterCanDecide() throws Exception {
        CompanyMcpConfirmation pending = awaiting(chat("s1", "m1"));
        assertThat(confirmations.pending("u1", "a1", null)).extracting(c -> c.id()).containsExactly(pending.id());
        assertThat(confirmations.pending("u2", "a1", null)).isEmpty(); // somebody else's card is never shown
        assertThat(confirmations.pending("u1", "other", null)).isEmpty(); // nor in another agent's chat

        assertThatThrownBy(() -> confirmations.confirm(pending.id(), "u2")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> confirmations.cancel(pending.id(), "u2")).isInstanceOf(NotFoundException.class);

        var done = confirmations.confirm(pending.id(), "u1");
        assertThat(done.status()).isEqualTo("confirmed");
        assertThat(done.systemName()).isEqualTo("工单");
        assertThat(done.operationName()).isEqualTo("更新工单");
        assertThat(confirmations.pending("u1", "a1", null)).isEmpty();
        assertThatThrownBy(() -> confirmations.cancel(pending.id(), "u1")).isInstanceOf(ConflictException.class);
    }

    @Test
    void anExpiredCardCannotBeConfirmedAndIsNotListed() throws Exception {
        confirmations.setTimings(0, 300, 5);
        var denied = confirmations.require(chat("s1", "m2"), systems.rows.get("s1"), operations.rows.get("o2"),
                JSON.readTree("{\"id\":\"2\"}"));
        assertThat(denied.confirmed()).isFalse();
        assertThat(denied.reason()).contains("超时");
        var card = store.rows.values().iterator().next();
        assertThat(card.status()).isEqualTo(CompanyMcpConfirmation.Status.EXPIRED);
        assertThat(confirmations.pending("u1", "a1", null)).isEmpty();
        assertThatThrownBy(() -> confirmations.confirm(card.id(), "u1")).isInstanceOf(ConflictException.class);
    }

    @Test
    void theSameTurnWithOtherArgumentsGetsAnotherCard() throws Exception {
        CompanyMcpConfirmation first = awaiting(chat("s9", "m1"));
        confirmations.confirm(first.id(), "u1");
        confirmations.setTimings(0, 300, 5);
        // the same turn again: confirmed call is reused, a different id raises a new card that then expires
        var ok = confirmations.require(chat("s9", "m1"), systems.rows.get("s1"), operations.rows.get("o2"),
                JSON.readTree("{\"id\":\"1\"}"));
        assertThat(ok.confirmed()).isTrue();
        assertThat(ok.confirmedBy()).isEqualTo("u1");
        var otherArgs = confirmations.require(chat("s9", "m1"), systems.rows.get("s1"), operations.rows.get("o2"),
                JSON.readTree("{\"id\":\"2\"}"));
        assertThat(otherArgs.confirmed()).isFalse();
        assertThat(store.rows).hasSize(2);
    }
}
