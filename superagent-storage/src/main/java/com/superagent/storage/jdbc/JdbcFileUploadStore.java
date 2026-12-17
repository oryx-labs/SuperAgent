package com.superagent.storage.jdbc;

import com.superagent.core.file.FileUploadStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Unfinished uploads, so a broken connection can be resumed instead of starting over. */
public class JdbcFileUploadStore implements FileUploadStore {

    private static final String COLUMNS = "id, owner, size, received, parts, storage, created_at";
    private static final RowMapper<Upload> ROW = (rs, i) -> new Upload(rs.getString("id"), rs.getString("owner"),
            rs.getLong("size"), rs.getLong("received"), rs.getInt("parts"), rs.getString("storage"),
            PgTime.instant(rs, "created_at"));

    private final JdbcTemplate jdbc;

    public JdbcFileUploadStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void create(Upload u) {
        jdbc.update("INSERT INTO file_upload (company_id, " + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), u.id(), u.owner(), u.size(), u.received(), u.parts(), u.storage(),
                PgTime.ts(u.createdAt()));
    }

    @Override
    public Optional<Upload> find(String id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM file_upload WHERE company_id = ? AND id = ?", ROW,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public boolean advance(String id, long received, long nowReceived) {
        return jdbc.update("UPDATE file_upload SET received = ?, parts = parts + 1 WHERE company_id = ? AND id = ? AND received = ?",
                nowReceived, TenantSchema.company(), id, received) == 1;
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM file_upload WHERE company_id = ? AND id = ?", TenantSchema.company(), id);
    }

    @Override
    public List<Upload> startedBefore(Instant before) {
        return jdbc.query("SELECT " + COLUMNS + " FROM file_upload WHERE company_id = ? AND created_at < ?", ROW,
                TenantSchema.company(), PgTime.ts(before));
    }
}
