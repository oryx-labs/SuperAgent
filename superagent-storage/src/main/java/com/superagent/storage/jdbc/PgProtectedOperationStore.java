package com.superagent.storage.jdbc;

import com.superagent.core.security.ProtectedOperation;
import com.superagent.core.security.ProtectedOperationStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** {@code protected_operation}: external side-effecting operations, recorded before they run (§5.4). */
public class PgProtectedOperationStore implements ProtectedOperationStore {

    private static final String COLUMNS = "id, operation_key, task_id, step, user_id, credential, tool, target, "
            + "params_json, content_version, status, approval, external_id, result, created_at, updated_at";

    private final JdbcTemplate jdbc;

    public PgProtectedOperationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(ProtectedOperation op) {
        jdbc.update("INSERT INTO protected_operation (company_id, " + COLUMNS
                        + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                TenantSchema.company(), op.id(), op.operationKey(), clip(op.taskId(), 64), clip(op.step(), 128),
                clip(op.userId(), 64), clip(op.credential(), 32), op.tool(), clip(op.target(), 255), op.paramsJson(),
                clip(op.contentVersion(), 128), op.status(), clip(op.approval(), 128), clip(op.externalId(), 255),
                op.result(), PgTime.ts(op.createdAt()), PgTime.ts(op.updatedAt()));
    }

    @Override
    public Optional<ProtectedOperation> find(String id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM protected_operation WHERE company_id = ? AND id = ?",
                (rs, n) -> op(rs), TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<ProtectedOperation> findByKey(String operationKey) {
        return jdbc.query("SELECT " + COLUMNS + " FROM protected_operation WHERE company_id = ? AND operation_key = ?"
                        + " ORDER BY created_at DESC LIMIT 1",
                (rs, n) -> op(rs), TenantSchema.company(), operationKey).stream().findFirst();
    }

    @Override
    public boolean transition(String id, Set<String> from, String to, String approval, String externalId,
                              String result, Instant now) {
        if (from == null || from.isEmpty()) {
            return false;
        }
        // Lists built with List.of refuse nulls and these are mostly null (a claim has no approval, id or result).
        List<Object> args = new ArrayList<>();
        args.add(to);
        args.add(clip(approval, 128));
        args.add(clip(externalId, 255));
        args.add(result);
        args.add(PgTime.ts(now));
        args.add(TenantSchema.company());
        args.add(id);
        args.addAll(from);
        int n = jdbc.update("UPDATE protected_operation SET status = ?, approval = COALESCE(?, approval),"
                + " external_id = COALESCE(?, external_id), result = COALESCE(?, result), updated_at = ?"
                + " WHERE company_id = ? AND id = ? AND status IN ("
                + String.join(", ", java.util.Collections.nCopies(from.size(), "?")) + ")", args.toArray());
        return n > 0;
    }

    @Override
    public List<ProtectedOperation> expire(String cutoff, Instant now) {
        List<ProtectedOperation> rows = jdbc.query("SELECT " + COLUMNS + " FROM protected_operation"
                        + " WHERE company_id = ? AND status = ? AND updated_at < ?",
                (rs, n) -> op(rs), TenantSchema.company(), ProtectedOperation.EXECUTING, PgTime.ts(Instant.parse(cutoff)));
        for (ProtectedOperation r : rows) {
            transition(r.id(), Set.of(ProtectedOperation.EXECUTING), ProtectedOperation.UNKNOWN, null, null,
                    "timed out in EXECUTING", now);
        }
        return rows;
    }

    private static ProtectedOperation op(ResultSet rs) throws SQLException {
        return new ProtectedOperation(rs.getString("id"), rs.getString("operation_key"), rs.getString("task_id"),
                rs.getString("step"), rs.getString("user_id"), rs.getString("credential"), rs.getString("tool"),
                rs.getString("target"), rs.getString("params_json"), rs.getString("content_version"),
                rs.getString("status"), rs.getString("approval"), rs.getString("external_id"), rs.getString("result"),
                PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));
    }

    private static String clip(String v, int max) {
        return v == null ? null : v.length() <= max ? v : v.substring(0, max);
    }
}
