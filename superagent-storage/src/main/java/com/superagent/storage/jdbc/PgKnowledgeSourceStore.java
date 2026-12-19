package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeBase;
import com.superagent.core.knowledge.KnowledgeSourceState;
import com.superagent.core.knowledge.KnowledgeSourceStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Index states of the built-in knowledge base's sources, one row per source. */
public class PgKnowledgeSourceStore implements KnowledgeSourceStore {

    private final JdbcTemplate jdbc;

    public PgKnowledgeSourceStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final RowMapper<KnowledgeSourceState> mapper = (rs, i) -> new KnowledgeSourceState(
            rs.getString("source_type"), rs.getString("source_id"),
            KnowledgeSourceState.Status.valueOf(rs.getString("status").toUpperCase(Locale.ROOT)),
            empty(rs.getString("error")), rs.getInt("chunks"), PgTime.instant(rs, "updated_at"));

    @Override
    public void save(KnowledgeSourceState s) {
        jdbc.update("INSERT INTO knowledge_source (company_id, base_id, source_type, source_id, status, error, chunks, "
                        + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, base_id, source_type, "
                        + "source_id) DO UPDATE SET status = EXCLUDED.status, error = EXCLUDED.error, "
                        + "chunks = EXCLUDED.chunks, updated_at = EXCLUDED.updated_at",
                TenantSchema.company(), KnowledgeBase.BUILTIN_ID, s.sourceType(), s.sourceId(),
                s.status().name().toLowerCase(Locale.ROOT), s.error(), s.chunks(), PgTime.ts(s.updatedAt()));
    }

    @Override
    public Optional<KnowledgeSourceState> find(String sourceType, String sourceId) {
        return jdbc.query("SELECT * FROM knowledge_source WHERE company_id = ? AND base_id = ? AND source_type = ? "
                        + "AND source_id = ?", mapper, TenantSchema.company(), KnowledgeBase.BUILTIN_ID, sourceType,
                sourceId).stream().findFirst();
    }

    @Override
    public Map<String, KnowledgeSourceState> find(String sourceType, Collection<String> sourceIds) {
        Map<String, KnowledgeSourceState> out = new LinkedHashMap<>();
        if (sourceIds == null || sourceIds.isEmpty()) {
            return out;
        }
        List<String> ids = new ArrayList<>(sourceIds);
        StringBuilder sql = new StringBuilder("SELECT * FROM knowledge_source WHERE company_id = ? AND base_id = ? "
                + "AND source_type = ? AND source_id IN (");
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company(), KnowledgeBase.BUILTIN_ID, sourceType));
        for (int i = 0; i < ids.size(); i++) {
            sql.append(i == 0 ? "?" : ", ?");
            args.add(ids.get(i));
        }
        sql.append(")");
        jdbc.query(sql.toString(), rs -> {
            KnowledgeSourceState s = mapper.mapRow(rs, 0);
            out.put(s.sourceId(), s);
        }, args.toArray());
        return out;
    }

    @Override
    public List<KnowledgeSourceState> list(String sourceType) {
        return jdbc.query("SELECT * FROM knowledge_source WHERE company_id = ? AND base_id = ? AND source_type = ?",
                mapper, TenantSchema.company(), KnowledgeBase.BUILTIN_ID, sourceType);
    }

    @Override
    public void remove(String sourceType, String sourceId) {
        jdbc.update("DELETE FROM knowledge_source WHERE company_id = ? AND base_id = ? AND source_type = ? "
                        + "AND source_id = ?", TenantSchema.company(), KnowledgeBase.BUILTIN_ID, sourceType, sourceId);
    }

    private static String empty(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
