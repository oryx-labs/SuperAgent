package com.superagent.storage.jdbc;

import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * People in a company ({@code app_user}). Roles are kept as a comma-separated string. Usernames compare regardless of
 * case, as people type them differently ({@code LOWER(username)} is unique per company); emails are stored lower-case.
 * Save updates by (company, id), else inserts; delete is a hard delete.
 */
public class PgUserStore implements UserStore {

    private static final String COLUMNS =
            "(company_id, id, username, display_name, roles, enabled, password_hash, phone, external_id, source, "
                    + "created_at, updated_at, must_change_password, manager_user_id, left_at, email)";

    private final JdbcTemplate jdbc;

    public PgUserStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<User> mapper = (rs, n) -> new User(
            rs.getString("id"),
            rs.getString("username"),
            emptyToNull(rs.getString("display_name")),
            parseRoles(rs.getString("roles")),
            rs.getBoolean("enabled"),
            emptyToNull(rs.getString("password_hash")),
            emptyToNull(rs.getString("phone")),
            emptyToNull(rs.getString("external_id")),
            UserSource.valueOf(rs.getString("source")),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "updated_at"),
            rs.getBoolean("must_change_password"),
            emptyToNull(rs.getString("manager_user_id")),
            PgTime.instant(rs, "left_at"),
            emptyToNull(rs.getString("email")));

    @Override
    public List<User> listUsers() {
        return jdbc.query("SELECT * FROM app_user WHERE company_id = ? ORDER BY created_at", mapper,
                TenantSchema.company());
    }

    @Override
    public Optional<User> findById(String id) {
        return one("SELECT * FROM app_user WHERE company_id = ? AND id = ?", id);
    }

    @Override
    public Optional<User> findByUsername(String username) {
        return username == null ? Optional.empty()
                : one("SELECT * FROM app_user WHERE company_id = ? AND LOWER(username) = LOWER(?)", username);
    }

    @Override
    public Optional<User> findByPhone(String phone) {
        return phone == null ? Optional.empty()
                : one("SELECT * FROM app_user WHERE company_id = ? AND phone = ?", phone);
    }

    // Deliberately across companies: a phone number is one person on the whole platform (sign-in by phone).
    @Override
    public Optional<PhoneAccount> findByPhoneGlobal(String phone) {
        if (phone == null || phone.isBlank()) {
            return Optional.empty();
        }
        return jdbc.query("SELECT * FROM app_user WHERE phone = ?",
                (rs, n) -> new PhoneAccount(rs.getString("company_id"), mapper.mapRow(rs, n)), phone)
                .stream().findFirst();
    }

    @Override
    public void recordLastLoginMethod(String userId, String method) {
        if (userId == null || method == null) {
            return;
        }
        jdbc.update("UPDATE app_user SET last_login_method = ? WHERE company_id = ? AND id = ?",
                method, TenantSchema.company(), userId);
    }

    @Override
    public Optional<String> lastLoginMethod(String userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT last_login_method FROM app_user WHERE company_id = ? AND id = ?",
                        (rs, n) -> emptyToNull(rs.getString("last_login_method")), TenantSchema.company(), userId)
                .stream().filter(Objects::nonNull).findFirst();
    }

    @Override
    public Map<String, String> lastLoginMethods() {
        Map<String, String> out = new HashMap<>();
        jdbc.query("SELECT id, last_login_method FROM app_user WHERE company_id = ?", rs -> {
            String m = emptyToNull(rs.getString("last_login_method"));
            if (m != null) {
                out.put(rs.getString("id"), m);
            }
        }, TenantSchema.company());
        return out;
    }

    @Override
    public Optional<User> findByEmail(String email) {
        String stored = emailOrNull(email);
        return stored == null ? Optional.empty()
                : one("SELECT * FROM app_user WHERE company_id = ? AND email = ?", stored);
    }

    @Override
    public Optional<User> findByExternalId(String externalId) {
        return externalId == null ? Optional.empty()
                : one("SELECT * FROM app_user WHERE company_id = ? AND external_id = ?", externalId);
    }

    // Deliberately across companies, like findByPhoneGlobal.
    @Override
    public boolean phoneInUse(String phone, String exceptUserId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM app_user WHERE phone = ? AND NOT (company_id = ? AND id = ?)",
                Integer.class, phone, TenantSchema.company(), exceptUserId == null ? "" : exceptUserId);
        return n != null && n > 0;
    }

    // Update by (company, id), else insert: a username taken in the company then fails on the unique key instead of
    // overwriting that other user.
    @Override
    public User save(User u) {
        int updated = jdbc.update("UPDATE app_user SET username = ?, display_name = ?, roles = ?, enabled = ?, "
                        + "password_hash = ?, phone = ?, external_id = ?, source = ?, updated_at = ?, "
                        + "must_change_password = ?, email = ? WHERE company_id = ? AND id = ?",
                u.username(), nn(u.displayName()), String.join(",", u.roles()), u.enabled(), nn(u.passwordHash()),
                phoneOrNull(u.phone()), nn(u.externalId()), u.source().name(), PgTime.ts(u.updatedAt()),
                u.mustChangePassword(), emailOrNull(u.email()), TenantSchema.company(), u.id());
        if (updated == 0) {
            jdbc.update("INSERT INTO app_user " + COLUMNS + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    TenantSchema.company(), u.id(), u.username(), nn(u.displayName()), String.join(",", u.roles()),
                    u.enabled(), nn(u.passwordHash()), phoneOrNull(u.phone()), nn(u.externalId()), u.source().name(),
                    PgTime.ts(u.createdAt()), PgTime.ts(u.updatedAt()), u.mustChangePassword(), nn(u.managerUserId()),
                    PgTime.ts(u.leftAt()), emailOrNull(u.email()));
        }
        return u;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM app_user WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    private Optional<User> one(String sql, Object arg) {
        return jdbc.query(sql, mapper, TenantSchema.company(), arg).stream().findFirst();
    }

    /** Emails are compared case-insensitively; a blank one is stored as NULL so it never matches. */
    static String emailOrNull(String email) {
        return email == null || email.isBlank() ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    /** NULL, not "", for no number: the unique key on phone lets any number of rows have none. */
    static String phoneOrNull(String phone) {
        return phone == null || phone.isBlank() ? null : phone;
    }

    private static Set<String> parseRoles(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
