package com.superagent.storage.jdbc;

import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A phone number belongs to one user on the whole platform. */
@ExtendWith(InCompany.class)
class UserPhoneStoreTest {

    private static JdbcTemplate db() {
        return PgTestDb.fresh("phone");
    }

    private static User user(String id, String phone) {
        Instant now = Instant.now();
        return new User(id, id, null, Set.of("USER"), true, null, phone, null, UserSource.LOCAL, now, now);
    }

    @Test
    void numberIsUniqueAcrossCompaniesAndLookupDoesNotLeak() {
        PgUserStore store = new PgUserStore(db());
        store.save(user("a", "+8613800138000"));
        store.save(user("b", null));
        store.save(user("c", "")); // no number twice: fine

        assertThatThrownBy(() -> store.save(user("d", "+8613800138000"))).isInstanceOf(DuplicateKeyException.class);
        assertThat(store.findByPhone("+8613800138000")).hasValueSatisfying(u -> assertThat(u.id()).isEqualTo("a"));

        TenantContext.run(InCompany.OTHER, () -> {
            assertThat(store.findByPhone("+8613800138000")).isEmpty();
            assertThat(store.phoneInUse("+8613800138000", null)).isTrue();
            assertThatThrownBy(() -> store.save(user("a", "+8613800138000"))).isInstanceOf(DuplicateKeyException.class);
        });
    }
}
