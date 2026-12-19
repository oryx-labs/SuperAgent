-- A router being drained stops taking new work (no new turns, no cluster jobs: it lets its leases run out) so it can
-- be stopped or upgraded without cutting off other work (docs/prd/superagent-cluster.html §12).

ALTER TABLE cluster_node ADD COLUMN draining BOOLEAN NOT NULL DEFAULT FALSE;
