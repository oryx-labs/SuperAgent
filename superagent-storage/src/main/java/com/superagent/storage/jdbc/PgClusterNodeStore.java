package com.superagent.storage.jdbc;

import com.superagent.core.cluster.ClusterNode;
import com.superagent.core.cluster.ClusterNodeStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The deployment's nodes: a platform table, not company-scoped. */
public class PgClusterNodeStore implements ClusterNodeStore {

    private static final String SELECT = "SELECT node_id, roles, address, version, started_at, last_seen_at, draining "
            + "FROM cluster_node";

    private final JdbcTemplate jdbc;

    public PgClusterNodeStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(ClusterNode node) {
        jdbc.update("INSERT INTO cluster_node (node_id, roles, address, version, started_at, last_seen_at, draining) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (node_id) DO UPDATE SET roles = EXCLUDED.roles, "
                        + "address = EXCLUDED.address, version = EXCLUDED.version, started_at = EXCLUDED.started_at, "
                        + "last_seen_at = EXCLUDED.last_seen_at, draining = EXCLUDED.draining",
                node.nodeId(), node.roles(), node.address(), node.version(), PgTime.ts(node.startedAt()),
                PgTime.ts(node.lastSeenAt()), node.draining());
    }

    @Override
    public void heartbeat(String nodeId, Instant at) {
        jdbc.update("UPDATE cluster_node SET last_seen_at = ? WHERE node_id = ?", PgTime.ts(at), nodeId);
    }

    @Override
    public void delete(String nodeId) {
        jdbc.update("DELETE FROM cluster_node WHERE node_id = ?", nodeId);
    }

    @Override
    public Optional<ClusterNode> find(String nodeId) {
        return jdbc.query(SELECT + " WHERE node_id = ?", (rs, i) -> node(rs), nodeId).stream().findFirst();
    }

    @Override
    public List<ClusterNode> list() {
        return jdbc.query(SELECT + " ORDER BY started_at", (rs, i) -> node(rs));
    }

    private static ClusterNode node(ResultSet rs) throws SQLException {
        return new ClusterNode(rs.getString("node_id"), rs.getString("roles"), rs.getString("address"),
                rs.getString("version"), PgTime.instant(rs, "started_at"), PgTime.instant(rs, "last_seen_at"),
                rs.getBoolean("draining"));
    }
}
