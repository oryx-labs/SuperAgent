package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * MySQL index of the built-in knowledge base. On MySQL the chunks carry an InnoDB FULLTEXT index with the ngram parser
 * (Chinese and English alike, by 2-character grams), searched in boolean mode: every word must occur, ranked by
 * relevance; when no chunk has them all, any of them will do. Where there is no such index (H2 in tests, or it could
 * not be made) and for one-character words (shorter than a gram), it falls back to LIKE, each word required.
 */
public class MysqlKnowledgeChunkStore implements KnowledgeChunkStore {

    private static final Logger log = LoggerFactory.getLogger(MysqlKnowledgeChunkStore.class);
    static final String FULLTEXT_INDEX = "ft_knowledge_chunk";
    /** Characters boolean mode reads as operators; a word is searched as text, never as syntax. */
    private static final Pattern OPERATORS = Pattern.compile("[+\\-<>()~*\"@]");
    private static final int GRAM = 2; // ngram_token_size's default: shorter words aren't in the index

    private final JdbcTemplate jdbc;
    private final boolean fulltext;

    public MysqlKnowledgeChunkStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        TenantSchema.create(jdbc, """
                CREATE TABLE IF NOT EXISTS knowledge_chunk (
                  company_id        VARCHAR(64)  NOT NULL,
                  id                VARCHAR(64)  NOT NULL,
                  base_id           VARCHAR(64)  NOT NULL,
                  source_type       VARCHAR(32)  NOT NULL,
                  source_id         VARCHAR(64)  NOT NULL,
                  seq               INT          NOT NULL,
                  title             VARCHAR(255),
                  locator           VARCHAR(255),
                  text              TEXT         NOT NULL,
                  owner             VARCHAR(255),
                  agent_id          VARCHAR(64),
                  project_id        VARCHAR(64),
                  source_updated_at DATETIME(3)  NOT NULL,
                  PRIMARY KEY (company_id, id),
                  KEY idx_knowledge_source (company_id, base_id, source_type, source_id),
                  KEY idx_knowledge_scope (company_id, owner, agent_id, project_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        this.fulltext = ensureFulltext();
    }

    /**
     * Makes the ngram FULLTEXT index once. InnoDB's default stopword list holds one-letter words ("a", "i"), and the
     * ngram parser drops every gram that contains a stopword, which would leave most English out of the index; so the
     * index is built with an empty stopword list of its own. Without MySQL, or without the right to build it, search
     * stays on LIKE (logged once here), which is correct, only slower and unranked.
     */
    private boolean ensureFulltext() {
        Boolean made = jdbc.execute((ConnectionCallback<Boolean>) con -> {
            if (!con.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("mysql")) {
                return false;
            }
            try (Statement st = con.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'knowledge_chunk' "
                        + "AND index_name = '" + FULLTEXT_INDEX + "'")) {
                    if (rs.next() && rs.getInt(1) > 0) {
                        return true;
                    }
                }
                try {
                    st.execute("CREATE TABLE IF NOT EXISTS knowledge_ft_stopword (value VARCHAR(30)) ENGINE=InnoDB");
                    String schema;
                    try (ResultSet rs = st.executeQuery("SELECT DATABASE()")) {
                        rs.next();
                        schema = rs.getString(1);
                    }
                    // Read when the index is built; on this connection only, then put back.
                    st.execute("SET SESSION innodb_ft_user_stopword_table = '" + schema + "/knowledge_ft_stopword'");
                    st.execute("ALTER TABLE knowledge_chunk ADD FULLTEXT INDEX " + FULLTEXT_INDEX
                            + " (title, text) WITH PARSER ngram");
                    return true;
                } catch (SQLException e) {
                    log.warn("knowledge search stays on LIKE: the FULLTEXT index could not be made ({})", e.getMessage());
                    return false;
                } finally {
                    try {
                        st.execute("SET SESSION innodb_ft_user_stopword_table = DEFAULT");
                    } catch (SQLException ignored) {
                        // only index builds read it; a pooled connection keeping it changes no query
                    }
                }
            }
        });
        return Boolean.TRUE.equals(made);
    }

    private final RowMapper<KnowledgeChunk> mapper = (rs, n) -> new KnowledgeChunk(
            rs.getString("id"), rs.getString("base_id"), rs.getString("source_type"), rs.getString("source_id"),
            rs.getInt("seq"), rs.getString("title"), rs.getString("locator"), rs.getString("text"),
            rs.getString("owner"), rs.getString("agent_id"), rs.getString("project_id"),
            instant(rs, "source_updated_at"));

    @Override
    public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
        deleteSource(baseId, sourceType, sourceId);
        for (KnowledgeChunk c : chunks) {
            jdbc.update("INSERT INTO knowledge_chunk (company_id, id, base_id, source_type, source_id, seq, title, "
                            + "locator, text, owner, agent_id, project_id, source_updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    TenantSchema.company(), c.id(), c.baseId(), c.sourceType(), c.sourceId(), c.seq(), c.title(),
                    c.locator(), c.text(), c.owner(), c.agentId(), c.projectId(), utc(c.sourceUpdatedAt()));
        }
    }

    @Override
    public void deleteSource(String baseId, String sourceType, String sourceId) {
        jdbc.update("DELETE FROM knowledge_chunk WHERE company_id = ? AND base_id = ? AND source_type = ? "
                        + "AND source_id = ?", TenantSchema.company(), baseId, sourceType, sourceId);
    }

    @Override
    public List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId, int limit) {
        List<String> words = words(query);
        if (words.isEmpty()) {
            return List.of();
        }
        List<String> grams = words.stream().filter(w -> w.length() >= GRAM).toList();
        List<String> shortWords = words.stream().filter(w -> w.length() < GRAM).toList();
        if (!fulltext || grams.isEmpty()) {
            return like(words, owner, agentId, projectId, limit);
        }
        List<KnowledgeChunk> all = matching(grams, true, shortWords, owner, agentId, projectId, limit);
        // Nothing has every word: rank what has some of them, rather than answer nothing.
        return !all.isEmpty() || grams.size() == 1 ? all
                : matching(grams, false, shortWords, owner, agentId, projectId, limit);
    }

    private List<KnowledgeChunk> matching(List<String> grams, boolean every, List<String> shortWords, String owner,
                                          String agentId, String projectId, int limit) {
        // In boolean mode the ngram parser searches each word as a phrase of its grams.
        String against = grams.stream().map(w -> (every ? "+" : "") + w).reduce((a, b) -> a + " " + b).orElseThrow();
        StringBuilder sql = new StringBuilder("SELECT *, MATCH(title, text) AGAINST (? IN BOOLEAN MODE) AS score "
                + "FROM knowledge_chunk WHERE company_id = ? AND MATCH(title, text) AGAINST (? IN BOOLEAN MODE) ");
        List<Object> args = new ArrayList<>(List.of(against, TenantSchema.company(), against));
        for (String w : shortWords) {
            sql.append("AND (LOWER(title) LIKE ? ESCAPE '!' OR LOWER(text) LIKE ? ESCAPE '!') ");
            args.add(likePattern(w));
            args.add(likePattern(w));
        }
        sql.append("AND (owner = ? OR agent_id = ? OR project_id = ?) ORDER BY score DESC, source_updated_at DESC LIMIT ?");
        args.addAll(Arrays.asList(owner, agentId, projectId, limit));
        return jdbc.query(sql.toString(), mapper, args.toArray());
    }

    /** Every word must occur, in the title or the text; newest first. */
    private List<KnowledgeChunk> like(List<String> words, String owner, String agentId, String projectId, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM knowledge_chunk WHERE company_id = ? ");
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company()));
        for (String w : words) {
            sql.append("AND (LOWER(title) LIKE ? ESCAPE '!' OR LOWER(text) LIKE ? ESCAPE '!') ");
            args.add(likePattern(w));
            args.add(likePattern(w));
        }
        sql.append("AND (owner = ? OR agent_id = ? OR project_id = ?) ORDER BY source_updated_at DESC LIMIT ?");
        args.addAll(Arrays.asList(owner, agentId, projectId, limit));
        return jdbc.query(sql.toString(), mapper, args.toArray());
    }

    /** The query's words, lower-cased, without boolean-mode operators. */
    static List<String> words(String query) {
        if (query == null) {
            return List.of();
        }
        return Arrays.stream(OPERATORS.matcher(query.toLowerCase(Locale.ROOT)).replaceAll(" ").split("\\s+"))
                .filter(w -> !w.isBlank()).distinct().limit(10).toList();
    }

    /** {@code %word%}, with the word's own %, _ and the escape character taken literally. */
    static String likePattern(String word) {
        return "%" + word.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime v = rs.getObject(column, LocalDateTime.class);
        return v == null ? null : v.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
