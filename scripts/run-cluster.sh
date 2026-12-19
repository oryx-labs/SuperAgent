#!/usr/bin/env bash
# Runs a local cluster of router+worker nodes on one machine, all sharing the same PostgreSQL (docs/prd/superagent-cluster.html).
#
#   scripts/run-cluster.sh              build once, then 2 nodes: node-1 on :18080, node-2 on :18081
#   NODES=3 scripts/run-cluster.sh      3 nodes (ports 18080, 18081, 18082 …)
#   SKIP_BUILD=1 scripts/run-cluster.sh  reuse the jar already in superagent-server/target
#
# Each node gets its own node id, advertise-url, workspace dir and run directory. Ctrl-C stops every node.
# Upgrading: drain a node on Admin → System Settings → Cluster (it stops taking new turns and lets its leases run out),
# wait for its running turns to finish, stop it, rebuild and start it again; repeat per router.
#
# Env: as in scripts/run-local.sh (RUN_DIR, JAVA_OPTS, docker/.env.dev for the shared PostgreSQL).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NODES="${NODES:-2}"
BASE_PORT="${BASE_PORT:-18080}"
RUN_DIR="${RUN_DIR:-$ROOT/run}"

cd "$ROOT"
if [ -f docker/.env.dev ]; then
  while IFS='=' read -r key value; do
    [[ "$key" =~ ^SUPERAGENT_STORAGE_PG_ ]] && [ -z "${!key:-}" ] && export "$key=$value"
  done < docker/.env.dev
fi
if [ "${SKIP_BUILD:-0}" != "1" ]; then
  mvn -q clean package -DskipTests -pl superagent-server,superagent-worker -am
fi

jar="$(ls -1t "$ROOT"/superagent-server/target/superagent-server-*.jar 2>/dev/null | grep -v -e '-sources' -e '\.original$' | head -n 1 || true)"
worker="$(ls -1t "$ROOT"/superagent-worker/target/superagent-worker-*-exec.jar 2>/dev/null | head -n 1 || true)"
if [ -z "$jar" ]; then
  echo "No executable jar in superagent-server/target: run without SKIP_BUILD=1." >&2
  exit 1
fi
if [ -z "$worker" ]; then
  echo "No Worker jar in superagent-worker/target: build first (without SKIP_BUILD=1)." >&2
  exit 1
fi
if [ -z "${SUPERAGENT_CLUSTER_SECRET:-}" ]; then
  echo "SUPERAGENT_CLUSTER_SECRET is not set: set one deployment secret shared by all nodes." >&2
  exit 1
fi

cluster_dir="$RUN_DIR/cluster-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$cluster_dir"
cp -f "$jar" "$cluster_dir/superagent-server.jar"

pids=()
cleanup() {
  for pid in "${pids[@]:-}"; do kill -TERM "$pid" 2>/dev/null || true; done
  wait 2>/dev/null || true
}
trap cleanup INT TERM EXIT

for i in $(seq 1 "$NODES"); do
  port=$((BASE_PORT + i - 1))
  node="node-$i"
  mkdir -p "$cluster_dir/$node"
  (
    cd "$cluster_dir/$node"
    exec java ${JAVA_OPTS:-} -jar "$cluster_dir/superagent-server.jar" \
      "--server.port=$port" \
      "--superagent.node.id=$node" \
      "--superagent.node.role=${SUPERAGENT_ROLE:-router+worker}" \
      "--superagent.node.advertise-url=http://127.0.0.1:$port" \
      "--superagent.worker.binary=$worker" \
      "--superagent.agent.workspace-dir=$cluster_dir/$node/workspaces" \
      "--spring.web.resources.static-locations=file:$ROOT/superagent-ui/src/main/resources/static/,classpath:/static/" \
      "$@"
  ) > "$cluster_dir/$node.log" 2>&1 &
  pids+=("$!")
  echo "$node → http://127.0.0.1:$port (log: $cluster_dir/$node.log)"
done

echo "Cluster of $NODES node(s) starting; Ctrl-C stops them all."
wait
