package com.superagent.storage.jdbc;

import com.superagent.core.notice.Notice;
import com.superagent.core.notice.NoticeStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

/** To-do items, one row per (owner, key). */
public class PgNoticeStore implements NoticeStore {

    private static final String INSERT = "(company_id, id, owner, notice_key, kind, state, title, body, actor, link_type, "
            + "link_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;

    public PgNoticeStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private Object[] params(Notice n) {
        return new Object[]{TenantSchema.company(), n.id(), n.owner(), n.key(), n.kind().name(), n.state().name(),
                nn(n.title()), nn(n.body()), nn(n.actor()), nn(n.linkType()), nn(n.linkId()),
                PgTime.ts(n.createdAt()), PgTime.ts(n.updatedAt())};
    }

    private final RowMapper<Notice> mapper = (rs, i) -> new Notice(rs.getString("id"), rs.getString("owner"),
            rs.getString("notice_key"), Notice.Kind.valueOf(rs.getString("kind")), Notice.State.valueOf(rs.getString("state")),
            rs.getString("title"), empty(rs.getString("body")), empty(rs.getString("actor")), empty(rs.getString("link_type")),
            empty(rs.getString("link_id")), PgTime.instant(rs, "created_at"), PgTime.instant(rs, "updated_at"));

    @Override
    public Optional<Notice> find(String id) {
        return jdbc.query("SELECT * FROM notice WHERE company_id = ? AND id = ?", mapper,
                TenantSchema.company(), id).stream().findFirst();
    }

    @Override
    public Optional<Notice> findByKey(String owner, String key) {
        return jdbc.query("SELECT * FROM notice WHERE company_id = ? AND owner = ? AND notice_key = ?", mapper,
                        TenantSchema.company(), owner, key)
                .stream().findFirst();
    }

    @Override
    public List<Notice> list(String owner, int limit) {
        return jdbc.query("SELECT * FROM notice WHERE company_id = ? AND owner = ? AND kind <> 'TRACK' "
                + "ORDER BY updated_at DESC LIMIT ?", mapper, TenantSchema.company(), owner, limit);
    }

    @Override
    public void save(Notice n) {
        jdbc.update("INSERT INTO notice " + INSERT + " ON CONFLICT (company_id, id) DO UPDATE SET"
                + " owner = EXCLUDED.owner, notice_key = EXCLUDED.notice_key, kind = EXCLUDED.kind, state = EXCLUDED.state,"
                + " title = EXCLUDED.title, body = EXCLUDED.body, actor = EXCLUDED.actor, link_type = EXCLUDED.link_type,"
                + " link_id = EXCLUDED.link_id, created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at",
                params(n));
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }

    private static String empty(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
