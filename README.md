# 智能工单与企业知识助手平台

> 基于 GitHub 竞品调研设计、按五阶段递进实现的工单核心 + AI 知识助手平台。
> 技术栈: Spring Boot 3 + MyBatis-Plus + MySQL 8 + Spring AI + RabbitMQ + Elasticsearch 8 + Ollama + FastAPI + scikit-learn

---

## 目录结构

```
项目二/
├── smart-ticket-java/      # Spring Boot 主后端 (Phase 1/3/4/5/6)
├── smart-ticket-python/    # FastAPI 分类服务 (Phase 2)
├── infra/                  # Docker Compose 一键启动
├── scripts/                # Phase 6 冒烟测试脚本
└── docs/                   # 接口文档与评测报告
```

---

## 六阶段路线图

| 阶段 | 范围 | 状态 |
|---|---|---|
| Phase 1 | 工单核心 (CRUD/RBAC/状态机) | 已完成 |
| Phase 2 | FastAPI 分类模型 + 置信度路由 | 已完成 |
| Phase 3 | Spring AI RAG 问答 + 引用校验 | 已完成 |
| Phase 4 | Transactional Outbox + RabbitMQ | 已完成 |
| Phase 5 | ES BM25 全文检索 + FULLTEXT Fallback | 已完成 |
| Phase 6 | 语义检索升级: Ollama Embedding + KNN + RRF 融合 + Outbox 并发安全 + Prometheus 监控 | 已完成 |

---

## 快速开始

### 一、前置环境

- JDK 17+
- Maven 3.9+
- Python 3.11+
- Docker + Docker Compose (推荐)
- Docker Hub 拉取受限地区可先本地 `mvn package -DskipTests` 再 `docker build -t smart-ticket-java:local --load .`，之后把 docker-compose.yml 中 `build: ../smart-ticket-java` 改为 `image: smart-ticket-java:local`
- MySQL 8.0 (本地或容器)

### 二、Phase 1 启动 (工单核心)

#### 方式 A: Docker Compose (推荐)

```powershell
cd 项目二\infra
# Phase 1-3: docker compose up -d mysql ticket-java
# Phase 4:   docker compose --profile phase4 up -d mysql rabbitmq ticket-java
# Phase 5:   docker compose --profile phase5 up -d mysql rabbitmq elasticsearch ticket-java
# Phase 6:   docker compose --profile phase6 up -d mysql rabbitmq elasticsearch ollama ticket-java
docker compose --profile phase6 up -d

# 首次使用 Phase 6 时，下载 embedding 模型
docker exec ticket-ollama ollama pull nomic-embed-text

# 重建索引 (生成向量)
curl -X POST http://localhost:8080/api/admin/knowledge/reindex \
  -H "Authorization: Bearer <admin_token>"

# 冒烟测试
cd ..\scripts; powershell -ExecutionPolicy Bypass -File p6_smoke.ps1
```

启动完成后:
- Java 后端: <http://localhost:8080/api>
- Swagger UI: <http://localhost:8080/api/doc.html>
- 健康检查: <http://localhost:8080/api/health>

#### 方式 B: 本地启动

```powershell
# 1. 启动 MySQL, 创建数据库 smart_ticket, 执行初始化脚本
mysql -u root -p < smart-ticket-java\src\main\resources\sql\schema.sql
mysql -u root -p < smart-ticket-java\src\main\resources\sql\data.sql

# 2. 启动 Spring Boot
cd smart-ticket-java
mvn spring-boot:run
```

### 三、Phase 2 启动 (分类服务)

```powershell
cd smart-ticket-python
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt

# 生成演示数据 + 训练模型
python -m scripts.gen_demo_data
python -m scripts.train --data data/train.csv --model_dir models

# 启动 FastAPI 服务 (端口 8001)
uvicorn app.main:app --host 0.0.0.0 --port 8001
```

---

## 演示账号

| 角色 | 用户名 | 密码 | 权限 |
|---|---|---|---|
| 管理员 | admin | 123456 | 工单分派、查看全部 |
| 处理人 (网络/硬件) | agent | 123456 | 处理/转派自己工单 |
| 处理人 (软件/账号) | agent2 | 123456 | 处理/转派自己工单 |
| 普通用户 | user | 123456 | 提交工单、查看自己工单 |

---

## 核心接口

### 认证

```bash
# 登录
curl -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"123456"}'

# 响应
{
  "code": 200,
  "data": {
    "token": "eyJhbGc...",
    "tokenType": "Bearer",
    "userId": 1,
    "username": "admin",
    "realName": "系统管理员",
    "role": "ADMIN",
    "expiresIn": 86400
  }
}
```

### 工单流程 (使用 Bearer Token)

```bash
# 1. 提交工单
curl -X POST http://localhost:8080/api/tickets \
  -H "Authorization: Bearer {token}" \
  -H "Content-Type: application/json" \
  -d '{"title":"VPN 连接不上","description":"连接超时","priority":"HIGH"}'

# 2. 管理员分派
curl -X POST http://localhost:8080/api/tickets/1/assign \
  -H "Authorization: Bearer {admin_token}" \
  -H "Content-Type: application/json" \
  -d '{"assigneeId":2,"remark":"网络组处理"}'

# 3. 处理人开始处理
curl -X POST http://localhost:8080/api/tickets/1/process \
  -H "Authorization: Bearer {agent_token}"

# 4. 处理人关闭工单
curl -X POST "http://localhost:8080/api/tickets/1/close?remark=已重启VPN服务" \
  -H "Authorization: Bearer {agent_token}"

# 5. 查看工单详情 + 状态历史
curl http://localhost:8080/api/tickets/1 \
  -H "Authorization: Bearer {token}"
```

### 分类服务 (Phase 2)

```bash
curl -X POST http://localhost:8001/classify \
  -H "Content-Type: application/json" \
  -d '{"title":"VPN 连接不上","description":"一直超时"}'

# 响应
{
  "category": "NETWORK",
  "confidence": 0.87,
  "model_version": "tfidf_v1.0",
  "inference_ms": 3.42,
  "low_confidence": false,
  "top_k": [
    {"category": "NETWORK", "confidence": 0.87},
    {"category": "OTHER", "confidence": 0.08},
    {"category": "SOFTWARE", "confidence": 0.03}
  ]
}
```

---

## 状态机

```
NEW ──分派──> ASSIGNED ──开始处理──> PROCESSING ──关闭──> CLOSED
                  │                                              ↑
                  ├──转派──> REASSIGNED ──开始处理──> PROCESSING ─┤
                  │                                              │
                  └──转派──> REASSIGNED ──再转派──> REASSIGNED ────┤
```

| 状态 | 含义 | 可执行操作 |
|---|---|---|
| NEW | 用户刚提交 | 分派、关闭 |
| ASSIGNED | 已分配给某处理人 | 转派、开始处理、关闭 |
| REASSIGNED | 已转派给新处理人 | 再转派、开始处理、关闭 |
| PROCESSING | 处理人正在处理 | 转派、关闭 |
| CLOSED | 工单关闭 | — |

---

## 下一阶段

**Phase 6 已完成**: 语义检索升级 (BM25 + KNN + RRF) + Outbox 并发安全 (SKIP LOCKED) + Prometheus 监控。

详细评测报告: [docs/phase6-eval.md](docs/phase6-eval.md)

下一阶段 (Phase 7) 候选: 中文分词器升级 (ik_max_word)、OpenTelemetry 全链路追踪、Alertmanager 集成。

详细对比与方案: 参考项目规划文档 [docs/project-plan.md](docs/project-plan.md)。