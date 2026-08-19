# 项目二 - 项目规划与对比报告

> 基于 GitHub 竞品调研, 详细规划文档见 Cursor plans 目录
> 本文档为本地归档副本, 用于团队 review

---

## 一、核心差异化 (vs GitHub 开源项目)

| 维度 | 现有开源 (代表: escalated-spring, myitsm, workOrderBackend) | 本平台 |
|---|---|---|
| 状态历史 | 无 / 仅日志 | 独立表 + 完整链路 (Create→Assign→Reassign→Process→Close) |
| 转派链路 | 部分支持 | 完整支持, 含权限校验 |
| AI 分类 | 无 | FastAPI 分类 + 置信度路由 (Phase 2) |
| RAG 知识问答 | 无 | Spring AI + 引用校验 + 文档版本管理 (Phase 3) |
| Outbox 事件 | 无 | Transactional Outbox + RabbitMQ (Phase 4) |
| 混合检索 | 无 | ES BM25 + 向量 + RRF (Phase 5) |

---

## 二、Phase 1 验收清单

- [x] 用户登录 (JWT)
- [x] RBAC 三角色: ADMIN / AGENT / USER
- [x] 工单创建 (USER/AGENT/ADMIN)
- [x] 管理员分派
- [x] 处理人转派
- [x] 处理人开始处理
- [x] 处理人/管理员关闭
- [x] 完整状态历史记录
- [x] 工单分页查询 (按状态/关键字/处理人/提交人)
- [x] Swagger API 文档
- [x] 统一异常处理 + Result 封装
- [x] BCrypt 密码加密
- [x] Docker Compose 一键启动

---

## 三、技术决策记录

### 3.1 为什么 MyBatis-Plus 而不是 JPA?

- 工单查询场景复杂 (多条件分页 + 状态历史 JOIN)
- MyBatis-Plus 的 LambdaQueryWrapper 可读性优于 JPA Specification
- 与团队技术栈一致

### 3.2 为什么 Knife4j 而不是原生 Swagger?

- 国内生态成熟, 中文 UI
- 支持 OAuth/JWT 在线调试
- 支持导出 OpenAPI

### 3.3 为什么用 @TableLogic 软删除?

- 工单与状态历史不应物理删除 (审计要求)
- 保留转派链路完整可追溯

### 3.4 Phase 2 为什么先做 TF-IDF 而不是直接上 Transformer?

- 冷启动阶段标注数据稀缺
- TF-IDF 训练快 (<1s)、可解释、零依赖
- 后续基于积累的标注数据升级为 chinese-roberta / distilbert

---

## 四、与 GitHub 调研的关键参考项目

| 项目 | 链接 | 借鉴点 |
|---|---|---|
| escalated-spring | github.com/escalated-dev/escalated-spring | 工单状态机设计思路 |
| workOrderBackend | github.com/mxnican/workOrderBackend | MySQL schema 设计参考 |
| spring-ai-business-copilot | github.com/qcodingdev/spring-ai-business-copilot | Phase 3 引用校验参考 |
| knowledgeops-agent | github.com/however-yir/knowledgeops-agent | Phase 5 混合检索架构 |
| spring-boot-starter-outbox | github.com/thgrcarvalho/spring-boot-starter-outbox | Phase 4 Outbox 实现参考 |