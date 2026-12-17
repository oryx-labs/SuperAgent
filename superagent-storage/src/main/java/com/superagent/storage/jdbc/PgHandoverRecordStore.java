package com.superagent.storage.jdbc;

import com.superagent.core.handover.HandoverRecord;
import com.superagent.core.handover.HandoverRecordStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** Handover audit rows. */
public class PgHandoverRecordStore implements HandoverRecordStore {

    private final JdbcTemplate jdbc;

    public PgHandoverRecordStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<HandoverRecord> mapper = (rs, n) -> new HandoverRecord(
            rs.getString("id"),
            rs.getString("from_user_id"),
            rs.getString("from_username"),
            rs.getString("to_user_id"),
            rs.getString("to_username"),
            rs.getString("by_user_id"),
            rs.getString("status"),
            rs.getString("summary_json"),
            PgTime.instant(rs, "created_at"),
            PgTime.instant(rs, "finished_at"));

    @Override
    public HandoverRecord save(HandoverRecord r) {
        jdbc.update("INSERT INTO handover_record"
                        + " (company_id, id, from_user_id, from_username, to_user_id, to_username, by_user_id, status,"
                        + " summary_json, created_at, finished_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, id) DO UPDATE SET"
                        + " from_user_id = EXCLUDED.from_user_id, from_username = EXCLUDED.from_username,"
                        + " to_user_id = EXCLUDED.to_user_id, to_username = EXCLUDED.to_username,"
                        + " by_user_id = EXCLUDED.by_user_id, status = EXCLUDED.status,"
                        + " summary_json = EXCLUDED.summary_json, created_at = EXCLUDED.created_at,"
                        + " finished_at = EXCLUDED.finished_at",
                TenantSchema.company(), r.id(), r.fromUserId(), r.fromUsername(), r.toUserId(), r.toUsername(),
                r.byUserId(), r.status(), r.summaryJson(), PgTime.ts(r.createdAt()), PgTime.ts(r.finishedAt()));
        return r;
    }

    @Override
    public Optional<HandoverRecord> find(String id) {
        return jdbc.query("SELECT * FROM handover_record WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public List<HandoverRecord> list(int limit) {
        int n = Math.max(1, Math.min(limit, 200));
        return jdbc.query("SELECT * FROM handover_record WHERE company_id = ? ORDER BY created_at DESC LIMIT ?",
                mapper, TenantSchema.company(), n);
    }
}
