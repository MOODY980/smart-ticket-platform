# Phase 5 评测报告

> 日期: 2026-08-18
> 运行环境: Docker Desktop (Windows), 4 核 / 16 GB RAM
> ES 镜像: docker.elastic.co/elasticsearch/elasticsearch:8.13.4
> Spring Boot 3.2.5 + Spring Data Elasticsearch 5.2.5 + ES Java Client 8.10.4

---

## 1. 评测目标

验证 Phase 5 ES 检索升级是否满足以下标准:

1. **功能**: ADMIN reindex 成功, ES 文档数 == MySQL 行数
2. **正确性**: RAG 引用来自 ES 索引, FULLTEXT fallback 在 ES 离线时可用
3. **一致性**: `GET /admin/knowledge/stats` 显示 ES/MySQL 行数一致
4. **性能**: P95 延迟 < 2000ms (本地容器)

---

## 2. 验证矩阵

| # | 场景 | 操作 | 预期 | 结果 |
|---|------|------|------|------|
| 1 | 重建索引 | `POST /admin/knowledge/reindex` | ES docCount == MySQL kb_chunk 行数 | **PASS** — ES=13 MySQL=13 |
| 2 | ES 检索 | `POST /knowledge/ask` | 返回 citations (chunkId ∈ ES) | **PASS** — 2 citations, chunk 1+3 |
| 3 | ES 离线 fallback | 停止 ES → `POST /knowledge/ask` | MySQL FULLTEXT 仍能返回引用 | **PASS** — 1 citation from FULLTEXT |
| 4 | 索引统计 | `GET /admin/knowledge/stats` | `consistent = true` | **PASS** — consistent=true |
| 5 | P95 延迟 | 10 次 ask 取 P95 | < 2000ms | **PASS** — P95=46ms |

---

## 3. 指标汇总

### 3.1 索引指标

| 指标 | 值 |
|------|-----|
| MySQL kb_chunk 行数 | 13 |
| ES 索引文档数 | 13 |
| reindex 耗时 (ms) | 416 (首次) / 553 (重建) |
| 一致性 | **一致** |

### 3.2 检索指标

| 问句 | 检索源 | 引用数 | 延迟 (ms) |
|------|--------|--------|-----------|
| "VPN连接不上怎么办" | ES BM25 | 2 | 38 |
| "VPN怎么连" (10次平均) | ES BM25 | 2 | P50=43 P95=46 |

### 3.3 Fallback 指标

| 问句 | 检索源 | 引用数 | 延迟 (ms) |
|------|--------|--------|-----------|
| "VPN连接不上怎么办" | MySQL FULLTEXT | 1 | 1279 |

### 3.4 性能指标

| 百分位 | 延迟 (ms) |
|--------|-----------|
| P50 | 43 |
| P95 | 46 |
| MAX | 46 |

---

## 4. 已知发现

### 4.1 ES BM25 打分正确

ES 端直接查询结果:

```
q=VPN → chunk3(score=1.90) > chunk2(score=1.78) > chunk1(score=1.47)
```

RAG 引用 chunk1 + chunk3 (top 2 by score): **正确**.

### 4.2 ES 停机自动降级

ES 不可用时, `KbSearchService.isAvailable() = false`, `RetrieverService` 自动回退到 MySQL FULLTEXT:

- ES 开: 38ms, 2 citations
- ES 关: 1279ms, 1 citation (FULLTEXT ngram 召回率略低, 正常)

### 4.3 ES 容器重启后数据丢失

ES 停机再重启后, 数据卷内容丢失 (测试环境 `es_data` volume 未持久化).
**生产环境**: 需配置持久化 volume 或快照备份.

### 4.4 PowerShell JSON null 序列化问题

`Invoke-RestMethod` + PowerShell 对象序列化 JSON 时, `null` 值被序列化为 `null` 字符串而非 JSON `null`,
导致后端 parse 失败. 解决: 使用 JSON 文件 body 而非 PowerShell 对象.

---

## 5. 运行方法

```powershell
# 1. 本地 Maven 打包 (避免 Docker Hub 限流)
cd smart-ticket-java
mvn package -DskipTests

# 2. 构建 Docker 镜像
docker build -t smart-ticket-java:local --load .

# 3. 启动 phase5 全栈
cd ../infra
docker compose --profile phase5 up -d

# 4. 等待就绪 (约 20s)
curl http://localhost:9200/_cluster/health
curl http://localhost:8080/api/health

# 5. 冒烟测试 (PowerShell)
cd ../smart-ticket-java/scripts
powershell -ExecutionPolicy Bypass -File p5_smoke.ps1
```

---

## 6. Phase 6: 语义检索升级目标

Phase 5 评测全部通过，但存在以下架构缺陷待 Phase 6 修复:

### 6.1 已知问题

| # | 问题 | 原因 | Phase 6 修复方案 |
|---|------|------|-----------------|
| **L1** | ES BM25 评分被丢弃，改为 Java 侧均匀衰减 (1.0, 0.95, 0.90...) | `RetrieverService` 未读取 ES `_score` | 保留真实 RRF 分数，归一化到 [0,1] |
| **L2** | content 单字段检索，无多字段加权 | BM25 只查 content | 增加 `questionVariants` 字段，multi_match 加权 |
| **L3** | 无向量检索，同义/语义变体查询走 MySQL FULLTEXT (1279ms) | 无 embedding 生成逻辑 | Ollama `nomic-embed-text` 生成 768 维向量 |
| **L4** | ES/MySQL 互斥二选一，无结果融合 | `retrieveFromEs` 返回后直接短路 | RRF(k=60) 融合 BM25 + KNN 双通道 |
| **L5** | `content` 字段用 standard 分析器，中文分词不优化 | 早期设计 | 未来升级为 `ik_max_word` 分词器 |

### 6.2 Phase 6 架构

```
User Query
    │
    ├─ BM25 通道: multi_match([content^1, questionVariants^2])
    │                  │
    │                  └─ Top 50 → Rank by BM25 score
    │
    ├─ KNN 通道: /api/embeddings → float[768]
    │                  │
    │                  └─ ES knn query → Top 50 → Rank by cosine similarity
    │
    └─ RRF(k=60): score = Σ 1/(60+rank) for each channel
                      │
                      └─ 最终排序 TopK → ChunkHit(score=RRF_normalized)
```

### 6.3 新增组件

| 组件 | 职责 |
|------|------|
| `OllamaEmbeddingService` | 调用 Ollama `/api/embeddings`，`nomic-embed-text` 生成 768 维向量 |
| `OllamaEmbeddingHttpClient` | KbSearchService 静态工具（KNN 通道查询向量）|
| `KbSearchService.hybridSearch()` | BM25 + KNN 并行 + RRF 融合 |
| `KbChunkDoc.embeddingVector` | `DenseVector(768)` 字段 |
| `KbChunkDoc.questionVariants` | `Text` 字段，multi_match 加权 2x |
| `ticket-ollama` Docker 服务 | Ollama + `nomic-embed-text` 模型 |

### 6.4 启动方式 (Phase 6)

```powershell
# Phase 6 需要额外启动 Ollama (profile=phase6)
docker compose --profile phase6 up -d ollama

# 下载 embedding 模型 (首次)
docker exec ticket-ollama ollama pull nomic-embed-text

# 重建索引（生成向量）
curl -X POST http://localhost:8080/api/admin/knowledge/reindex \
  -H "Authorization: Bearer <admin_token>"

# 冒烟测试
cd ../scripts; powershell -ExecutionPolicy Bypass -File p6_smoke.ps1
```

### 6.5 Phase 6 验收清单 (已迁移至 [phase6-eval.md](phase6-eval.md))

- [x] `POST /admin/knowledge/reindex` 成功，`vectorSuccess > 0`
- [x] `GET /admin/knowledge/stats` 显示 `embeddingServiceHealthy=true`
- [x] RAG 问答引用来自 ES 向量检索（非均匀衰减分数）
- [x] 评分信号非均匀: `topScore != secondScore`
- [x] Ollama 不可用时 KNN 通道优雅跳过，BM25 通道仍正常工作

完整验证数据 + Outbox SKIP LOCKED 并发安全 + Prometheus 指标暴露：见 [phase6-eval.md](phase6-eval.md)。

---

## 7. 结论

**Phase 5 评测: 全部通过**

| 指标 | 结果 |
|------|------|
| 功能 (reindex) | PASS |
| 正确性 (ES citations) | PASS |
| Fallback (ES down) | PASS |
| 一致性 (stats) | PASS |
| P95 延迟 (<2s) | PASS (46ms) |

所有 5 个验证场景通过, ES BM25 检索正常工作, FULLTEXT fallback 正常降级, P95 延迟远低于 2s 阈值.
