-- Cluster nodes and cluster-wide leases (docs/prd/superagent-cluster.html): one deployment's routers and workers,
-- and who holds each single job (scheduler, IM connection, retention …). Platform-wide: no company_id.

CREATE TABLE cluster_node (
  node_id      VARCHAR(128)  NOT NULL PRIMARY KEY,
  roles        VARCHAR(64)   NOT NULL,
  address      VARCHAR(255),
  version      VARCHAR(64),
  started_at   TIMESTAMPTZ(3) NOT NULL,
  last_seen_at TIMESTAMPTZ(3) NOT NULL
);

CREATE TABLE cluster_lease (
  lease_key   VARCHAR(128)  NOT NULL PRIMARY KEY,
  owner       VARCHAR(128)  NOT NULL,
  version     BIGINT        NOT NULL,
  expires_at  TIMESTAMPTZ(3) NOT NULL,
  updated_at  TIMESTAMPTZ(3) NOT NULL
);
