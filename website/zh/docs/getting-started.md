---
title: 快速开始
description: 用 Docker 或发布包为公司部署 OryxWork，完成设置，把第一项工作跑通。
---

# 快速开始

OryxWork 是自托管的：部署在你们自己的服务器上，配合 PostgreSQL 16+（带 pgvector）使用。每个[版本](https://github.com/oryx-labs/SuperAgent/releases)提供 Docker 镜像和发布包两种方式。

## 部署

### 方式一：Docker（推荐）

镜像里预装了 Java 21、Node.js 24、PostgreSQL 16（含 pgvector 和 pg_bigm）和编码 Agent CLI（Claude Code、Codex、Qwen Code、Kimi、DeepSeek、GLM），一个容器就是完整安装：

```bash
docker run -d --name superagent -p 18080:18080 \
  -v superagent-data:/app/data \
  -v superagent-logs:/app/logs \
  -v superagent-home:/home/superagent \
  ghcr.io/oryx-labs/superagent:latest
```

首次启动会在 `/app/data/pg` 下建库、建账号并生成密码，之后重启沿用。

几个常见配置：
- **需要代理访问模型 API**：加 `-e HTTPS_PROXY=http://…`
- **用自己的 PostgreSQL**：设 `SUPERAGENT_STORAGE_PG_URL`（以及 `_USERNAME`、`_PASSWORD`）
- **用 Compose**：`cp docker/.env.example docker/.env`，再 `docker compose -f docker/docker-compose.yml --env-file docker/.env up -d`

### 方式二：发布包

需要 **Java 21+** 和 **PostgreSQL 16+（带 pgvector）**。pg_bigm 可选，用于中文全文索引加速。

发布包目录结构：

```text
superagent-<version>/
├── bin/      superagent-start.sh、superagent-stop.sh
├── config/   application.yml、superagent.env
├── libs/     superagent.jar
├── logs/
└── data/     agent 与 task 的工作区
```

首次启动前，在 `config/superagent.env` 里填数据库连接（文件权限保持 `600`）：

```bash
SUPERAGENT_STORAGE_PG_URL=jdbc:postgresql://127.0.0.1:5432/superagent
SUPERAGENT_STORAGE_PG_USERNAME=superagent
SUPERAGENT_STORAGE_PG_PASSWORD=<密码>
```

启动命令：

```bash
bin/superagent-start.sh          # 后台启动
bin/superagent-start.sh force    # 重启
bin/superagent-stop.sh           # 停止
```

启动脚本会检查 Java 版本，健康检查通过后才报告成功。

## 验证部署

服务启动后，访问 `http://<host>:18080`，出现登录页说明部署成功。也可以用命令行检查：

```bash
curl http://localhost:18080/api/v1/meta
```

返回 JSON 说明服务正常。

## 完成初始设置（管理员）

在登录页点「注册一个组织」，注册后得到管理员账号（密码只显示一次，首次登录时修改）。之后在管理后台完成以下设置：

**1. 配置模型**

进入「模型」页，安装需要的 Agent CLI，添加公司的 API Key。每个 Key 会用真实请求验证，失败时会说明原因。

**2. 基本设置**

「系统设置 → 基本设置」：填写公司名称、Logo、默认模型。如果员工通过代理或域名访问，在这里填对外地址。

**3. 连接配置**

「系统设置 → 连接配置」：按需配置 GitHub / Gitee OAuth 应用和飞书应用，员工才能在连接页授权让 Agent 访问这些系统。详见[连接与消息](./connectors)。

**4. 文件存储**

「系统设置 → 文件存储」：默认存在服务器本地，也可以切换到 S3 兼容存储。

**5. 添加用户**

「用户」页：添加可以登录的员工（用户名和密码，或手机号）。

## 开始第一项工作

设置完成后，员工登录进来可以这样开始：

1. 打开 **Agent**，新建一个 Agent，设好性格、使用的模型和 Skills，然后开始对话。
2. 把复杂的事交给 **SuperAgent**：它会拆解成计划，请你确认，然后分给多个 Agent 去做。
3. 长任务放到**任务**里跑；定期重复的事做成**自动化**。
4. 在**连接**页，授权 Agent 可以以你的身份访问的系统（比如 GitHub、飞书）。
5. **待办**里会聚合需要你处理的事，以及 Agent 完成后等你查看的结果。

## 本地开发

```bash
mvn clean install                           # 构建并测试所有模块
mvn -pl superagent-server spring-boot:run   # 在 :18080 上运行
```

发版：在 pom 里升好版本号后打 tag 并推送（`git tag v1.2.3 && git push origin v1.2.3`），CI 会自动发布 GitHub Release（发布包 + `.sha256`）和 Docker 镜像。标题以 `release: …` 开头的 Pull Request 只做发布前检查，不触发发布。
