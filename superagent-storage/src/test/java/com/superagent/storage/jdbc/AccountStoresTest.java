package com.superagent.storage.jdbc;

import com.superagent.core.audit.AuditEvent;
import com.superagent.core.audit.AuditQuery;
import com.superagent.core.invitation.Invitation;
import com.superagent.core.mfa.MfaSetting;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.token.ApiToken;
import com.superagent.core.verification.VerificationCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Sign-in and account stores on PostgreSQL: what each keeps, upserts, and that one company never sees another's. */
@ExtendWith(InCompany.class)
class AccountStoresTest {

    private final JdbcTemplate db = PgTestDb.fresh("accounts");
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @Test
    void verificationCodesCountLockAndExpire() {
        PgVerificationStore codes = new PgVerificationStore(db);
        codes.save(new VerificationCode("c1", "+8613800000001", "1.1.1.1", "h", now.plusSeconds(300), false, 0, null,
                now.minusSeconds(10)));
        codes.save(new VerificationCode("c2", "+8613800000001", "1.1.1.1", "h2", now.plusSeconds(300), false, 0, null,
                now));

        assertThat(codes.latest("+8613800000001")).hasValueSatisfying(c -> {
            assertThat(c.id()).isEqualTo("c2");
            assertThat(c.createdAt()).isEqualTo(now); // the instant comes back exactly, whatever the JVM's zone
        });
        assertThat(codes.countByPhoneSince("+8613800000001", now.minusSeconds(60))).isEqualTo(2);
        assertThat(codes.countByIpSince("1.1.1.1", now.plusSeconds(1))).isZero();

        assertThat(codes.recordFailure("c2", 2, now.plusSeconds(600))).isEqualTo(1);
        assertThat(codes.lockedUntil("+8613800000001", now)).isEmpty();
        assertThat(codes.recordFailure("c2", 2, now.plusSeconds(600))).isEqualTo(2);
        assertThat(codes.lockedUntil("+8613800000001", now)).contains(now.plusSeconds(600));

        codes.markUsed("c2");
        assertThat(codes.latest("+8613800000001")).hasValueSatisfying(c -> assertThat(c.used()).isTrue());
        assertThat(codes.deleteCreatedBefore(now.minusSeconds(5))).isEqualTo(1);
    }

    @Test
    void mfaApiTokensAndInvitationsStayInTheirCompany() {
        PgMfaStore mfa = new PgMfaStore(db);
        mfa.save(new MfaSetting("u1", "enc", false, List.of("a", "b"), now, null, null));
        mfa.save(new MfaSetting("u1", "enc", true, List.of("a"), now, now, 42L));
        assertThat(mfa.find("u1")).hasValueSatisfying(m -> {
            assertThat(m.enabled()).isTrue();
            assertThat(m.recoveryHashes()).containsExactly("a");
            assertThat(m.lastCounter()).isEqualTo(42L);
        });
        mfa.save(new MfaSetting("u2", "enc", false, List.of(), now, null, null));
        assertThat(mfa.find("u2")).hasValueSatisfying(m -> assertThat(m.lastCounter()).isNull());

        PgApiTokenStore tokens = new PgApiTokenStore(db);
        tokens.save(new ApiToken("t1", "hash-1", "personal", "u1", null, List.of("chat"), now, "u1", null, null, null));
        tokens.touch("t1", now.plusSeconds(5));
        assertThat(tokens.findByHash("hash-1")).hasValueSatisfying(t -> {
            assertThat(t.lastUsedAt()).isEqualTo(now.plusSeconds(5));
            assertThat(t.scopes()).containsExactly("chat");
        });
        assertThat(tokens.listByUser("u1")).hasSize(1);

        PgInvitationStore invitations = new PgInvitationStore(db);
        invitations.save(new Invitation("i1", "inv-hash", "bob", "Bob", null, List.of("USER"), "u1", now,
                now.plusSeconds(3600), null, null));
        assertThat(invitations.listOpen(now)).hasSize(1);
        assertThat(invitations.findByHashGlobal("inv-hash")).hasValueSatisfying(ci -> {
            assertThat(ci.companyId()).isEqualTo(InCompany.ID);
            assertThat(ci.invitation().username()).isEqualTo("bob");
        });

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(mfa.find("u1")).isEmpty();
            assertThat(tokens.findByHash("hash-1")).isEmpty();
            assertThat(invitations.listOpen(now)).isEmpty();
            // The link itself is opened before sign-in, so it is found from anywhere, with its own company.
            assertThat(invitations.findByHashGlobal("inv-hash")).hasValueSatisfying(
                    ci -> assertThat(ci.companyId()).isEqualTo(InCompany.ID));
        });
    }

    @Test
    void quotasUpsertAndARemindersGoesOutOnce() {
        PgUserQuotaStore quotas = new PgUserQuotaStore(db);
        quotas.setLimit("u1", 20.0);
        quotas.setLimit("u1", 35.5);
        assertThat(quotas.limits()).containsEntry("u1", 35.5).hasSize(1);
        quotas.setLimit("u1", null);
        assertThat(quotas.limits()).isEmpty();

        assertThat(quotas.markReminded("u1", "2026-12", 80)).isTrue();
        assertThat(quotas.markReminded("u1", "2026-12", 80)).isFalse();
        TenantContext.run(InCompany.OTHER, () -> assertThat(quotas.markReminded("u1", "2026-12", 80)).isTrue());
    }

    @Test
    void auditSearchesByPersonRegardlessOfCase() {
        PgAuditEventStore audit = new PgAuditEventStore(db);
        audit.append(new AuditEvent("e1", "u1", "Ada Lovelace", "USER", "login", null, null, null, "SUCCESS",
                "1.1.1.1", "ua", null, now));
        audit.append(new AuditEvent("e2", "u2", "Bob", "USER", "settings.update", null, null, null, "SUCCESS",
                null, null, "x", now.plusSeconds(1), "ag-1"));

        assertThat(audit.query(new AuditQuery(List.of(), "ada", null, null, 1, 20)).items())
                .extracting(AuditEvent::id).containsExactly("e1");
        assertThat(audit.query(new AuditQuery(List.of("settings.update"), null, null, null, 1, 20)).total()).isEqualTo(1);
        assertThat(audit.query(new AuditQuery(List.of(), null, now, now.plusSeconds(1), 1, 20)).items())
                .extracting(AuditEvent::id).containsExactly("e1");
        assertThat(audit.query(new AuditQuery(List.of("settings.update"), null, null, null, 1, 20)).items())
                .singleElement().satisfies(e -> assertThat(e.agentId()).isEqualTo("ag-1"));
        assertThat(audit.deleteBefore(now.plusSeconds(1))).isEqualTo(1);
        TenantContext.run(InCompany.OTHER, () ->
                assertThat(audit.query(new AuditQuery(List.of(), null, null, null, 1, 20)).total()).isZero());
    }
}
