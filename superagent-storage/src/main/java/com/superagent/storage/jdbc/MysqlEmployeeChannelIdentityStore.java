package com.superagent.storage.jdbc;

import com.superagent.core.channel.EmployeeChannelIdentity;
import com.superagent.core.channel.EmployeeChannelIdentityStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/** MySQL: one encrypted token per employee and channel. */
public class MysqlEmployeeChannelIdentityStore implements EmployeeChannelIdentityStore {

    private final JdbcTemplate jdbc;

    public MysqlEmployeeChannelIdentityStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS channel_employee_identity (
                  company_id   VARCHAR(64)  NOT NULL,
                  owner        VARCHAR(128) NOT NULL,
                  channel      VARCHAR(32)  NOT NULL,
                  external_id  VARCHAR(128),
                  token_cipher VARCHAR(2048) NOT NULL,
                  enabled      TINYINT      NOT NULL,
                  created_at   DATETIME(3)  NOT NULL,
                  updated_at   DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, owner, channel)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    private final RowMapper<EmployeeChannelIdentity> mapper = (rs, i) -> new EmployeeChannelIdentity(
            rs.getString("owner"), rs.getString("channel"), rs.getString("external_id"),
            rs.getString("token_cipher"), rs.getInt("enabled") != 0,
            instant(rs, "created_at"), instant(rs, "updated_at"));

    @Override
    public Optional<EmployeeChannelIdentity> find(String owner, String channel) {
        return jdbc.query("SELECT * FROM channel_employee_identity WHERE company_id = ? AND owner = ? AND channel = ?",
                mapper, TenantSchema.company(), owner, channel).stream().findFirst();
    }

    @Override
    public void save(EmployeeChannelIdentity identity) {
        jdbc.update("REPLACE INTO channel_employee_identity (company_id, owner, channel, external_id, token_cipher, "
                        + "enabled, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), identity.owner(), identity.channel(), identity.externalId(),
                identity.tokenCipher(), identity.enabled() ? 1 : 0, utc(identity.createdAt()),
                utc(identity.updatedAt()));
    }

    @Override
    public void delete(String owner, String channel) {
        jdbc.update("DELETE FROM channel_employee_identity WHERE company_id = ? AND owner = ? AND channel = ?",
                TenantSchema.company(), owner, channel);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime at = rs.getObject(column, LocalDateTime.class);
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
