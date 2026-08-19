# API 接口文档

> 详细接口定义见 Swagger UI: <http://localhost:8080/api/doc.html>

## 统一响应格式

```json
{
  "code": 200,
  "message": "success",
  "data": {...},
  "timestamp": 1723891200000
}
```

- `code = 200` 成功
- `code = 400` 业务异常 / 参数错误
- `code = 401` 未登录
- `code = 403` 无权限
- `code = 500` 系统异常

## 错误码约定

| 状态码 | 含义 |
|---|---|
| 200 | 成功 |
| 400 | 参数错误 / 业务规则违反 |
| 401 | JWT 缺失或过期 |
| 403 | 角色无权限 |
| 500 | 系统异常 |

---

## 工单接口 (前缀 `/api/tickets`)

| 方法 | 路径 | 角色 | 说明 |
|---|---|---|---|
| POST | `/` | USER/AGENT/ADMIN | 提交工单 |
| GET | `/{id}` | 任意已登录 | 工单详情 + 状态历史 |
| GET | `/` | 任意已登录 | 分页查询 |
| POST | `/{id}/assign` | ADMIN | 分派工单 |
| POST | `/{id}/reassign` | ADMIN/AGENT | 转派工单 |
| POST | `/{id}/process` | AGENT | 开始处理 |
| POST | `/{id}/close` | ADMIN/AGENT | 关闭工单 |

### 提交工单

```
POST /api/tickets
```

请求:
```json
{
  "title": "VPN 连接不上",
  "description": "连接超时, 错误码 800",
  "priority": "HIGH"
}
```

响应:
```json
{
  "code": 200,
  "data": {
    "id": 1,
    "ticketNo": "T202608170001",
    "title": "VPN 连接不上",
    "description": "连接超时, 错误码 800",
    "priority": "HIGH",
    "status": "NEW",
    "submitterId": 4,
    "slaDeadline": "2026-08-17T13:33:00",
    "createdAt": "2026-08-17T09:33:00"
  }
}
```

### 工单详情

```
GET /api/tickets/1
```

响应包含工单对象 + `history` 数组 (按时间正序):

```json
{
  "code": 200,
  "data": {
    "ticket": { "id": 1, "status": "ASSIGNED", ... },
    "history": [
      {
        "id": 1, "fromStatus": null, "toStatus": "NEW",
        "action": "CREATE", "operatorId": 4, "operatorRole": "USER",
        "createdAt": "2026-08-17T09:33:00"
      },
      {
        "id": 2, "fromStatus": "NEW", "toStatus": "ASSIGNED",
        "action": "ASSIGN", "operatorId": 1, "operatorRole": "ADMIN",
        "fromAssignee": null, "toAssignee": 2,
        "remark": "网络组处理",
        "createdAt": "2026-08-17T09:35:00"
      }
    ]
  }
}
```

### 分页查询

```
GET /api/tickets?pageNum=1&pageSize=10&status=ASSIGNED&keyword=VPN
```

支持的过滤参数:
- `status` - 工单状态
- `keyword` - 标题/描述模糊匹配
- `assigneeId` - 当前处理人
- `submitterId` - 提交人

---

## 认证接口 (前缀 `/api/auth`)

### 登录

```
POST /api/auth/login
```

请求:
```json
{ "username": "admin", "password": "123456" }
```

响应:
```json
{
  "code": 200,
  "data": {
    "token": "eyJhbGciOi...",
    "tokenType": "Bearer",
    "userId": 1,
    "username": "admin",
    "realName": "系统管理员",
    "role": "ADMIN",
    "expiresIn": 86400
  }
}
```

后续请求在 Header 中携带: `Authorization: Bearer {token}`

---

## 分类服务接口 (前缀 `/`, 端口 8001)

### 分类

```
POST /classify
```

请求:
```json
{ "title": "VPN 连接不上", "description": "一直超时" }
```

响应:
```json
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

Java 端调用约定:
- `low_confidence = true` 或 HTTP 503 → 记录原始工单, 转人工分类
- 记录 `category`、`confidence`、`model_version`、`inference_ms` 到工单扩展字段 (Phase 2 实现)