#!/usr/bin/env bash
# Runs SuperAgent locally: build (clean package, tests skipped), then run the jar on :18080.
#
#   scripts/run-local.sh                    build, then run
#   SKIP_BUILD=1 scripts/run-local.sh       run the jar already in superagent-server/target (a second instance)
#   scripts/run-local.sh --server.port=18099 --superagent.agent.workspace-dir=/tmp/sa/workspaces
#                                           anything after the script goes to the server as is
#
# Env: RUN_DIR (default <repo>/run, where superagent.env and the jar copies live), KEEP (copies kept, default 3), JAVA_OPTS,
#      KEEP_RUNNING=1 (leave a server this RUN_DIR started running: a second instance needs its own RUN_DIR and port).
# The working directory is superagent-server/, the same as under spring-boot:run, so ./data is where it always was.
# The UI is served straight from its source folder: front-end edits show on a browser refresh.
set -euo pipefail

# Modification time in epoch seconds, BSD (macOS) or GNU.
mtime() {
  stat -c %Y "$1" 2>/dev/null || stat -f %m "$1" 2>/dev/null || echo 0  # GNU first: GNU stat -f means the file system, not BSD's format
}

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUN_DIR="${RUN_DIR:-$ROOT/run}"
KEEP="${KEEP:-3}"

cd "$ROOT"
# The development database settings from docker/.env.dev, when there is one (variables already set win)
if [ -f docker/.env.dev ]; then
  while IFS='=' read -r key value; do
    [[ "$key" =~ ^SUPERAGENT_STORAGE_PG_ ]] && [ -z "${!key:-}" ] && export "$key=$value"
  done < docker/.env.dev
fi
if [ "${SKIP_BUILD:-0}" != "1" ]; then
  # clean: a class or jar left in target from an earlier build is how an old module ends up inside a new server jar.
  # package (not install): the executable jar already holds every module, and ~/.m2 is left alone.
  # superagent-worker too: the server starts its jar as the embedded Worker.
  mvn -q clean package -DskipTests -pl superagent-server,superagent-worker -am
fi

jar="$(ls -1t "$ROOT"/superagent-server/target/superagent-server-*.jar 2>/dev/null | grep -v -e '-sources' -e '\.original$' | head -n 1 || true)"
if [ -z "$jar" ]; then
  echo "No executable jar in superagent-server/target: run without SKIP_BUILD=1." >&2
  exit 1
fi

# Reusing an existing jar is meant for a second instance; say so when it is older than the code.
sha="$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)"
if [ "${SKIP_BUILD:-0}" = "1" ] && [ "$(mtime "$jar")" -lt "$(git -C "$ROOT" log -1 --format=%ct 2>/dev/null || echo 0)" ]; then
  echo "WARNING: $jar was built before the last commit ($sha): an older build." >&2
  echo "         Run without SKIP_BUILD=1 to build it first." >&2
fi

if [ -f "$RUN_DIR/superagent.env" ]; then
  set -a
  # shellcheck disable=SC1091
  . "$RUN_DIR/superagent.env"
  set +a
fi
# macOS has no bubblewrap (and macOS Docker can't run the sandbox driver): under auto the Worker refuses confined
# runs. For local development on macOS, start explicitly with SUPERAGENT_SANDBOX_MODE=off (runs go unconfined).
if [ "$(uname -s)" = "Darwin" ] && [ -z "${SUPERAGENT_SANDBOX_MODE:-}" ]; then
  echo "NOTE: no sandbox driver on macOS; set SUPERAGENT_SANDBOX_MODE=off to run agent tasks locally (unconfined)." >&2
fi

worker="$(ls -1t "$ROOT"/superagent-worker/target/superagent-worker-*-exec.jar 2>/dev/null | head -n 1 || true)"
if [ -z "$worker" ]; then
  echo "WARNING: no Worker jar in superagent-worker/target: the server runs without its embedded Worker." >&2
fi
# Run from a copy: a rebuild while it runs replaces the jar in target, and a JVM loads classes from a jar lazily, so
# a class not yet loaded after the replacement fails (ClassNotFoundException, e.g. logback's ThrowableProxy). Old
# copies are pruned; one still open by another instance keeps reading its own file.
mkdir -p "$RUN_DIR"
copy="$RUN_DIR/superagent-$(date +%Y%m%d-%H%M%S).jar"
cp -f "$jar" "$copy"
ls -1t "$RUN_DIR"/superagent-*.jar | tail -n +"$((KEEP + 1))" | while read -r old; do rm -f "$old"; done

# One server per run directory: a second one replaces the embedded Worker's credential, and the turns of the first one
# then lose their writable repositories without saying so. Stop what this directory started before, unless
# KEEP_RUNNING=1 says a second instance is wanted (it needs its own RUN_DIR and port to be safe).
if [ "${KEEP_RUNNING:-0}" != "1" ]; then
  running="$(ps -axo pid=,command= | awk -v needle=" -jar $RUN_DIR/superagent-" 'index($0, needle) && !/awk -v needle=/ {print $1}')"
  for pid in $running; do
    echo "Stopping the server this run directory started before (pid $pid); KEEP_RUNNING=1 keeps it."
    kill -TERM "$pid" 2>/dev/null || true
  done
  if [ -n "$running" ]; then
    alive="$running"
    for _ in $(seq 1 60); do
      left=""
      for pid in $alive; do kill -0 "$pid" 2>/dev/null && left="$left $pid"; done
      alive="$left"
      [ -z "$alive" ] && break
      sleep 0.5
    done
    for pid in $alive; do kill -KILL "$pid" 2>/dev/null || true; done
  fi
fi

cd "$ROOT/superagent-server"
echo "Running $copy (built from $jar, commit $sha)"
# shellcheck disable=SC2086
exec java ${JAVA_OPTS:-} -jar "$copy" \
  "--spring.web.resources.static-locations=file:$ROOT/superagent-ui/src/main/resources/static/,classpath:/static/" \
  "--superagent.worker.binary=${SUPERAGENT_WORKER_BINARY:-$worker}" \
  "--superagent.worker.local.roots=${SUPERAGENT_LOCAL_ROOTS:-$ROOT}" \
  "$@"
