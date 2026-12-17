package com.superagent.storage.jdbc;

import com.superagent.core.file.FileFolder;
import com.superagent.core.file.FileFolderStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Folders and placements. Nothing is ever deleted: folders carry a flag. */
public class PgFileFolderStore implements FileFolderStore {

    private static final String FOLDER = "(company_id, id, owner, name, parent_id, deleted, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String PLACEMENT = "(company_id, owner, file_id, folder_id, placed_by, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;

    public PgFileFolderStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<FileFolder> mapper = (rs, n) -> {
        String parent = rs.getString("parent_id");
        return new FileFolder(rs.getString("id"), rs.getString("owner"), rs.getString("name"),
                parent == null || parent.isEmpty() ? null : parent, rs.getBoolean("deleted"),
                PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));
    };

    @Override
    public Optional<FileFolder> find(String id) {
        return jdbc.query("SELECT * FROM file_folder WHERE company_id = ? AND id = ? AND NOT deleted", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public List<FileFolder> list(String owner) {
        return jdbc.query("SELECT * FROM file_folder WHERE company_id = ? AND owner = ? AND NOT deleted ORDER BY name",
                mapper, TenantSchema.company(), owner);
    }

    @Override
    public List<String> owners() {
        return jdbc.queryForList("SELECT DISTINCT owner FROM file_folder WHERE company_id = ? AND NOT deleted",
                String.class, TenantSchema.company());
    }

    @Override
    public Map<String, String> placements(String owner) {
        Map<String, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT file_id, folder_id FROM file_placement WHERE company_id = ? AND owner = ?",
                rs -> { out.put(rs.getString("file_id"), rs.getString("folder_id")); }, TenantSchema.company(), owner);
        return out;
    }

    @Override
    public void transferPlacements(String fromOwner, String toOwner) {
        if (fromOwner == null || toOwner == null || fromOwner.equals(toOwner)) {
            return;
        }
        Map<String, String> from = placements(fromOwner);
        if (from.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (Map.Entry<String, String> e : from.entrySet()) {
            jdbc.update("INSERT INTO file_placement " + PLACEMENT + " ON CONFLICT (company_id, owner, file_id) DO UPDATE SET"
                            + " folder_id = EXCLUDED.folder_id, placed_by = EXCLUDED.placed_by, updated_at = EXCLUDED.updated_at",
                    TenantSchema.company(), toOwner, e.getKey(), e.getValue(), "handover", PgTime.ts(now));
        }
        jdbc.update("DELETE FROM file_placement WHERE company_id = ? AND owner = ?",
                TenantSchema.company(), fromOwner);
    }

    @Override
    public void save(FileFolder f) {
        jdbc.update("INSERT INTO file_folder " + FOLDER + " ON CONFLICT (company_id, id) DO UPDATE SET name = EXCLUDED.name,"
                        + " owner = EXCLUDED.owner, parent_id = EXCLUDED.parent_id, deleted = EXCLUDED.deleted,"
                        + " created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), f.id(), f.owner(), f.name(), f.parentId() == null ? "" : f.parentId(), f.deleted(),
                PgTime.ts(f.createdAt()), PgTime.ts(f.updatedAt()));
    }

    @Override
    public void place(String owner, String fileId, String folderId, String by) {
        jdbc.update("INSERT INTO file_placement " + PLACEMENT + " ON CONFLICT (company_id, owner, file_id) DO UPDATE SET"
                        + " folder_id = EXCLUDED.folder_id, placed_by = EXCLUDED.placed_by, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), owner, fileId, folderId, by, PgTime.ts(Instant.now()));
    }
}
