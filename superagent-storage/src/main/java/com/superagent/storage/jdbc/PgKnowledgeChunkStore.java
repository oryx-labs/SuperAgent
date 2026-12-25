package com.superagent.storage.jdbc;

import com.superagent.core.knowledge.KnowledgeChunk;
import com.superagent.core.knowledge.KnowledgeChunkStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.postgresql.util.PGobject;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Index of the built-in knowledge base. With the pg_bigm extension the 2-gram GIN indexes on title and text serve the
 * ILIKE matching, so Chinese and English are searched alike and by substring; without it (an extension the deployment
 * has not installed) the same ILIKE runs unindexed, which is correct but slower. Every word must occur; when no chunk
 * has them all, chunks having some of them are ranked by how many they have. A word found in the title or a section
 * heading counts for more than one found only in the body.
 */
public class PgKnowledgeChunkStore implements KnowledgeChunkStore {

    private static final Logger log = LoggerFactory.getLogger(PgKnowledgeChunkStore.class);
    /** Characters boolean-mode search used to treat as operators; a word is searched as text, never as syntax. */
    private static final Pattern OPERATORS = Pattern.compile("[+\\-<>()~*\"@]");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final boolean bigm;

    public PgKnowledgeChunkStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        this.bigm = ensureBigm();
    }

    /**
     * Makes the 2-gram indexes when pg_bigm is available; a deployment without it still searches (unindexed ILIKE),
     * logged once here.
     */
    private boolean ensureBigm() {
        // Asked first: CREATE EXTENSION would raise and mark the pooled connection broken where pg_bigm isn't installed.
        Integer available = jdbc.queryForObject("SELECT COUNT(*) FROM pg_available_extensions WHERE name = 'pg_bigm'",
                Integer.class);
        if (available == null || available == 0) {
            log.warn("knowledge search runs without a 2-gram index: pg_bigm is not installed on this server"
                    + " (results stay correct, unindexed)");
            return false;
        }
        try {
            Boolean made = jdbc.execute((ConnectionCallback<Boolean>) con -> {
                try (var st = con.createStatement()) {
                    st.execute("CREATE EXTENSION IF NOT EXISTS pg_bigm");
                    st.execute("CREATE INDEX IF NOT EXISTS idx_knowledge_chunk_title_bigm ON knowledge_chunk"
                            + " USING gin (title gin_bigm_ops)");
                    st.execute("CREATE INDEX IF NOT EXISTS idx_knowledge_chunk_text_bigm ON knowledge_chunk"
                            + " USING gin (text gin_bigm_ops)");
                    return true;
                }
            });
            return Boolean.TRUE.equals(made);
        } catch (Exception e) {
            log.warn("knowledge search runs without a 2-gram index: pg_bigm is unavailable ({})", e.getMessage());
            return false;
        }
    }

    private final RowMapper<KnowledgeChunk> mapper = (rs, n) -> new KnowledgeChunk(
            rs.getString("id"), rs.getString("base_id"), rs.getString("source_type"), rs.getString("source_id"),
            rs.getInt("seq"), rs.getString("title"), rs.getString("locator"), rs.getString("text"),
            rs.getString("owner"), rs.getString("agent_id"), rs.getString("project_id"),
            PgTime.instant(rs, "source_updated_at"));

    @Override
    public List<KnowledgeChunk> ofSource(String sourceType, String sourceId) {
        return jdbc.query("SELECT * FROM knowledge_chunk WHERE company_id = ? AND source_type = ? AND source_id = ? "
                        + "ORDER BY seq",
                mapper, TenantSchema.company(), sourceType, sourceId);
    }

    @Override
    public void replaceSource(String baseId, String sourceType, String sourceId, List<KnowledgeChunk> chunks) {
        // One transaction: an interrupted re-index must not leave the source with no chunks at all.
        transactions.executeWithoutResult(status -> {
            deleteSource(baseId, sourceType, sourceId);
            for (KnowledgeChunk c : chunks) {
                jdbc.update("INSERT INTO knowledge_chunk (company_id, id, base_id, source_type, source_id, seq, title, "
                                + "locator, text, owner, agent_id, project_id, source_updated_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        TenantSchema.company(), c.id(), c.baseId(), c.sourceType(), c.sourceId(), c.seq(), c.title(),
                        c.locator(), c.text(), c.owner(), c.agentId(), c.projectId(), PgTime.ts(c.sourceUpdatedAt()));
            }
        });
    }

    @Override
    public void deleteSource(String baseId, String sourceType, String sourceId) {
        // The vectors go with their chunks: an embedding of a chunk that no longer exists has no meaning.
        String company = TenantSchema.company();
        jdbc.update("DELETE FROM knowledge_embedding e USING knowledge_chunk c"
                        + " WHERE e.company_id = c.company_id AND e.chunk_id = c.id AND c.company_id = ?"
                        + " AND c.base_id = ? AND c.source_type = ? AND c.source_id = ?",
                company, baseId, sourceType, sourceId);
        jdbc.update("DELETE FROM knowledge_chunk WHERE company_id = ? AND base_id = ? AND source_type = ? "
                + "AND source_id = ?", company, baseId, sourceType, sourceId);
    }

    @Override
    public void saveVectors(List<ChunkVector> vectors) {
        if (vectors.isEmpty()) {
            return;
        }
        String company = TenantSchema.company();
        java.time.Instant now = Instant.now();
        for (ChunkVector v : vectors) {
            jdbc.update("INSERT INTO knowledge_embedding (company_id, chunk_id, model, dim, embedding, updated_at)"
                            + " VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (company_id, chunk_id) DO UPDATE SET"
                            + " model = EXCLUDED.model, dim = EXCLUDED.dim, embedding = EXCLUDED.embedding,"
                            + " updated_at = EXCLUDED.updated_at",
                    company, v.chunkId(), v.model(), v.dim(), vector(v.vector()), PgTime.ts(now));
        }
    }

    @Override
    public List<VectorHit> searchVector(float[] query, String model, int dim, String owner, String agentId,
                                        String projectId, int limit) {
        return searchVector(query, model, dim, owner, agentId, projectId, List.of(), limit);
    }

    @Override
    public List<VectorHit> searchVector(float[] query, String model, int dim, String owner, String agentId,
                                        String projectId, List<String> fileIds, int limit) {
        PGobject target = vector(query);
        return jdbc.query("SELECT c.*, 1 - (e.embedding <=> ?) AS score FROM knowledge_embedding e"
                        + " JOIN knowledge_chunk c ON c.company_id = e.company_id AND c.id = e.chunk_id"
                        + " WHERE e.company_id = ? AND e.model = ? AND e.dim = ?"
                        + " AND (c.owner = ? OR c.agent_id = ? OR c.project_id = ?"
                        + " OR (c.source_type = 'file' AND c.source_id = ANY (?))"
                        + " OR (c.owner IS NULL AND c.agent_id IS NULL AND c.project_id IS NULL))"
                        + " ORDER BY e.embedding <=> ? LIMIT ?",
                (rs, n) -> new VectorHit(mapper.mapRow(rs, n), rs.getDouble("score")),
                target, TenantSchema.company(), model, dim, owner, agentId, projectId, ids(fileIds), target, limit);
    }

    @Override
    public boolean indexedTextSearch() {
        return bigm;
    }

    @Override
    public List<KnowledgeChunk> missingVectors(String model, int limit) {
        return jdbc.query("SELECT c.* FROM knowledge_chunk c WHERE c.company_id = ?"
                        + " AND NOT EXISTS (SELECT 1 FROM knowledge_embedding e WHERE e.company_id = c.company_id"
                        + " AND e.chunk_id = c.id AND e.model = ?) ORDER BY c.id LIMIT ?",
                mapper, TenantSchema.company(), model, limit);
    }

    /** A {@code vector} value for pgvector: its text form is {@code [x,y,…]}. */
    private static PGobject vector(float[] values) {
        PGobject out = new PGobject();
        out.setType("vector");
        StringBuilder text = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            text.append(i == 0 ? "" : ",").append(Float.toString(values[i]));
        }
        try {
            out.setValue(text.append(']').toString());
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("cannot encode an embedding", e);
        }
        return out;
    }

    @Override
    public List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId, int limit) {
        return search(query, owner, agentId, projectId, List.of(), limit);
    }

    @Override
    public List<KnowledgeChunk> search(String query, String owner, String agentId, String projectId,
                                       List<String> fileIds, int limit) {
        List<String> words = words(query);
        if (words.isEmpty()) {
            return List.of();
        }
        List<KnowledgeChunk> all = matching(words, true, owner, agentId, projectId, fileIds, limit);
        // Nothing has every word: rank what has some of them, rather than answer nothing.
        return !all.isEmpty() || words.size() == 1 ? all
                : matching(words, false, owner, agentId, projectId, fileIds, limit);
    }

    /** The ids as a {@code text[]} parameter; an empty one matches nothing. */
    private static String[] ids(List<String> fileIds) {
        return fileIds == null ? new String[0] : fileIds.toArray(String[]::new);
    }

    private List<KnowledgeChunk> matching(List<String> words, boolean every, String owner, String agentId,
                                          String projectId, List<String> fileIds, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM knowledge_chunk WHERE company_id = ? ");
        List<Object> args = new ArrayList<>(List.of(TenantSchema.company()));
        if (every) {
            for (String w : words) {
                sql.append("AND (title ILIKE ? ESCAPE '!' OR locator ILIKE ? ESCAPE '!' OR text ILIKE ? ESCAPE '!') ");
                addWord(args, w);
            }
        } else {
            sql.append("AND (");
            for (int i = 0; i < words.size(); i++) {
                sql.append(i == 0 ? "" : " OR ")
                        .append("(title ILIKE ? ESCAPE '!' OR locator ILIKE ? ESCAPE '!' OR text ILIKE ? ESCAPE '!')");
                addWord(args, words.get(i));
            }
            sql.append(") ");
        }
        // A chunk with no owner, agent or project is company-wide (synced external documents): everyone sees it.
        // The files of the caller's project are theirs to search too, whoever they were indexed under.
        sql.append("AND (owner = ? OR agent_id = ? OR project_id = ?"
                + " OR (source_type = 'file' AND source_id = ANY (?))"
                + " OR (owner IS NULL AND agent_id IS NULL AND project_id IS NULL)) ");
        args.addAll(Arrays.asList(owner, agentId, projectId, ids(fileIds)));
        // A hit in the title or a section heading weighs more than one in the body; matches of more words beat fewer,
        // and among equals the newer source goes first.
        sql.append("ORDER BY ").append(weightScore(words.size())).append(" DESC, source_updated_at DESC ");
        for (String w : words) {
            addWord(args, w);
        }
        sql.append("LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), mapper, args.toArray());
    }

    /** How much a hit in the title or a section heading outweighs one in the body. */
    static final int TITLE_WEIGHT = 2;
    static final int TEXT_WEIGHT = 1;

    private static void addWord(List<Object> args, String word) {
        String pattern = likePattern(word);
        args.add(pattern);
        args.add(pattern);
        args.add(pattern);
    }

    /** One SQL sum: per word, {@link #TITLE_WEIGHT} when the title or section heading has it, else {@link #TEXT_WEIGHT} in the body. */
    private static String weightScore(int words) {
        StringBuilder score = new StringBuilder("(");
        for (int i = 0; i < words; i++) {
            score.append(i == 0 ? "" : " + ")
                    .append("(CASE WHEN title ILIKE ? ESCAPE '!' OR locator ILIKE ? ESCAPE '!' THEN ")
                    .append(TITLE_WEIGHT).append(" ELSE 0 END")
                    .append(" + CASE WHEN text ILIKE ? ESCAPE '!' THEN ").append(TEXT_WEIGHT).append(" ELSE 0 END)");
        }
        return score.append(')').toString();
    }

    @Override
    public List<String> sources(String sourceType) {
        return jdbc.queryForList("SELECT DISTINCT source_id FROM knowledge_chunk WHERE company_id = ? "
                + "AND source_type = ? ORDER BY source_id", String.class, TenantSchema.company(), sourceType);
    }

    @Override
    public VectorCoverage coverage(String model) {
        if (model == null || model.isBlank()) {
            Long total = jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_chunk WHERE company_id = ?", Long.class,
                    TenantSchema.company());
            return new VectorCoverage(total == null ? 0 : total, 0);
        }
        Map<String, Object> row = jdbc.queryForMap("SELECT COUNT(*) AS total, COUNT(e.chunk_id) AS embedded "
                + "FROM knowledge_chunk c LEFT JOIN knowledge_embedding e ON e.company_id = c.company_id "
                + "AND e.chunk_id = c.id AND e.model = ? WHERE c.company_id = ?", model, TenantSchema.company());
        return new VectorCoverage(((Number) row.get("total")).longValue(),
                ((Number) row.get("embedded")).longValue());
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
}
