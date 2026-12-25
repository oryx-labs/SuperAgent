# syntax=docker/dockerfile:1
# SuperAgent image, in three stages:
#   cli-base  Java 21 + Node.js 24 + the coding-agent CLIs SuperAgent drives (published on its own as
#             ghcr.io/oryx-labs/superagent-base, for anyone who wants the CLIs without the server)
#   build     the release tarball (mvn -PreleaseTgz), or an already built one unpacked as-is when
#             RELEASE_TGZ names it in the context; built once on the build machine's own architecture
#   app       cli-base + the unpacked release
# Build from the repository root:  docker build -f docker/Dockerfile -t superagent .
# Build args: RELEASE_TGZ=dist/superagent-<version>.tar.gz skips Maven; EMBEDDING_MODEL_URL sets -Dembedding.model.url.

ARG NODE_IMAGE=node:24-bookworm-slim
ARG JRE_IMAGE=eclipse-temurin:21-jre
ARG MAVEN_IMAGE=maven:3.9.9-eclipse-temurin-21

FROM ${JRE_IMAGE} AS jre

# ---------------------------------------------------------------------------------------------------------------
FROM ${NODE_IMAGE} AS cli-base

ENV LANG=C.UTF-8 \
    JAVA_HOME=/opt/java/openjdk \
    NPM_CONFIG_PREFIX=/opt/cli \
    NPM_CONFIG_UPDATE_NOTIFIER=false \
    NPM_CONFIG_FUND=false \
    NPM_CONFIG_AUDIT=false
ENV PATH=/opt/cli/bin:${JAVA_HOME}/bin:${PATH}

COPY --from=jre /opt/java/openjdk /opt/java/openjdk

# git and ripgrep: what the agent CLIs expect to find; tini: a proper PID 1 for the CLI subprocesses;
# ffmpeg: transcription converts and cuts audio with it (any size, any format).
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl git ripgrep tini procps less ffmpeg bubblewrap \
 && rm -rf /var/lib/apt/lists/*

# Claude Code refuses to skip permissions as root, so everything runs as this user.
RUN groupadd --gid 10001 superagent \
 && useradd --uid 10001 --gid superagent --create-home --home-dir /home/superagent --shell /bin/bash superagent \
 && mkdir -p /opt/cli && chown superagent:superagent /opt/cli

USER superagent
# The CLIs the Workers in this image run (the embedded one, or one started with "worker"); a new image upgrades them.
# CLI_REFRESH: pass a new value (the release passes the date) to pull the latest CLIs instead of a cached layer.
ARG CLI_REFRESH=unset
RUN echo "CLIs as of ${CLI_REFRESH}" \
 && npm install -g \
      @anthropic-ai/claude-code@latest \
      @openai/codex@latest \
      @google/gemini-cli@latest \
      @qwen-code/qwen-code@latest \
      @moonshot-ai/kimi-code@latest \
      @deepseek-ai/dsh@latest \
 && npm cache clean --force \
 && java -version 2>&1 | head -1 && node --version \
 && claude --version && codex --version && gemini --version && qwen --version && kimi --version && dsh --version

WORKDIR /home/superagent

# ---------------------------------------------------------------------------------------------------------------
FROM --platform=$BUILDPLATFORM ${MAVEN_IMAGE} AS build
WORKDIR /src
ARG RELEASE_TGZ=
ARG EMBEDDING_MODEL_URL=
COPY . .
# The jar is the same on every architecture: build it once, natively. Tests run in CI, not here.
# RELEASE_TGZ (a path in the context): unpack that tarball instead of running Maven.
RUN --mount=type=cache,target=/root/.m2 \
    if [ -n "$RELEASE_TGZ" ] && [ -f "$RELEASE_TGZ" ]; then \
      mkdir -p /dist && tar -xzf "$RELEASE_TGZ" -C /dist --strip-components=1; \
    else \
      set --; \
      if [ -n "$EMBEDDING_MODEL_URL" ]; then set -- "-Dembedding.model.url=$EMBEDDING_MODEL_URL"; fi; \
      mvn -B -q -PreleaseTgz "$@" -DskipTests clean package \
      && mkdir -p /dist && tar -xzf superagent-server/target/superagent-*.tar.gz -C /dist --strip-components=1; \
    fi

# ---------------------------------------------------------------------------------------------------------------
FROM cli-base AS app

USER root
# PostgreSQL 16 with pgvector and pg_bigm (the PGDG apt repository, plus a source build of pg_bigm): the image
# carries its own database, so `docker run` alone is a working install. It is started by the entrypoint on the first
# run (cluster, role, database, extensions) and listens on 127.0.0.1 only; an external database is used instead when
# SUPERAGENT_STORAGE_PG_URL is set. The application role is not a superuser, so row-level security applies to it.
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl gnupg \
 && install -d /usr/share/postgresql-common/pgdg \
 && curl -fsSL https://www.postgresql.org/media/keys/ACCC4CF8.asc \
      -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc \
 && echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] https://apt.postgresql.org/pub/repos/apt bookworm-pgdg main" \
      > /etc/apt/sources.list.d/pgdg.list \
 && printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d && chmod +x /usr/sbin/policy-rc.d \
 && apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      postgresql-16 postgresql-16-pgvector postgresql-server-dev-16 git build-essential \
 && git clone --depth 1 https://github.com/pgbigm/pg_bigm.git /tmp/pg_bigm \
 && make -C /tmp/pg_bigm USE_PGXS=1 && make -C /tmp/pg_bigm USE_PGXS=1 install \
 && rm -rf /tmp/pg_bigm /var/lib/apt/lists/* /var/lib/postgresql /var/log/postgresql /etc/postgresql \
 && rm -f /usr/sbin/policy-rc.d
USER superagent

LABEL org.opencontainers.image.title="SuperAgent" \
      org.opencontainers.image.description="AI collaborative work system for companies" \
      org.opencontainers.image.source="https://github.com/oryx-labs/SuperAgent" \
      org.opencontainers.image.licenses="Apache-2.0"

WORKDIR /app
COPY --from=build --chown=superagent:superagent /dist/ /app/
COPY --chown=superagent:superagent --chmod=0755 docker/entrypoint.sh /app/bin/docker-entrypoint.sh

ENV SERVER_PORT=18080 \
    JAVA_OPTS="-Xms512m -Xmx2g"
# Agent workspaces, files, the Worker's credential, the private Node and the CLIs' own logins (their config under
# $HOME) survive upgrades; so does the database's data and the generated password under /app/data/pg*.
VOLUME ["/app/data", "/app/logs", "/home/superagent"]
EXPOSE 18080
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
  CMD curl -fsS "http://127.0.0.1:${SERVER_PORT}/actuator/health" > /dev/null || exit 1

ENTRYPOINT ["tini", "--", "/app/bin/docker-entrypoint.sh"]
