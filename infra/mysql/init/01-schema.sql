-- Docker 容器首次启动时自动执行
-- Phase 1 基础表结构 (与 smart-ticket-java/src/main/resources/sql/schema.sql 保持一致)

CREATE DATABASE IF NOT EXISTS smart_ticket
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE smart_ticket;

-- 用户表
CREATE TABLE IF NOT EXISTS sys_user (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    username        VARCHAR(64)     NOT NULL,
    password        VARCHAR(255)    NOT NULL,
    real_name       VARCHAR(64),
    email           VARCHAR(128),
    phone           VARCHAR(20),
    role            VARCHAR(32)     NOT NULL,
    status          TINYINT         NOT NULL DEFAULT 1,
    expertise       VARCHAR(255),
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
) ENGINE=InnoDB;

-- 工单表
CREATE TABLE IF NOT EXISTS ticket (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ticket_no       VARCHAR(32)     NOT NULL,
    title           VARCHAR(255)    NOT NULL,
    description     TEXT,
    priority        VARCHAR(16)     NOT NULL DEFAULT 'MEDIUM',
    status          VARCHAR(16)     NOT NULL DEFAULT 'NEW',
    category        VARCHAR(64),
    submitter_id    BIGINT          NOT NULL,
    assignee_id     BIGINT,
    sla_deadline    DATETIME,
    closed_at       DATETIME,
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_no (ticket_no),
    KEY idx_status (status),
    KEY idx_assignee (assignee_id)
) ENGINE=InnoDB;

-- 状态历史表
CREATE TABLE IF NOT EXISTS ticket_status_history (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ticket_id       BIGINT          NOT NULL,
    from_status     VARCHAR(16),
    to_status       VARCHAR(16)     NOT NULL,
    action          VARCHAR(32)     NOT NULL,
    operator_id     BIGINT          NOT NULL,
    operator_role   VARCHAR(32)     NOT NULL,
    from_assignee   BIGINT,
    to_assignee     BIGINT,
    remark          VARCHAR(512),
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ticket (ticket_id)
) ENGINE=InnoDB;

-- 工单评论
CREATE TABLE IF NOT EXISTS ticket_comment (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ticket_id       BIGINT          NOT NULL,
    user_id         BIGINT          NOT NULL,
    content         TEXT            NOT NULL,
    is_internal     TINYINT         NOT NULL DEFAULT 0,
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_ticket (ticket_id)
) ENGINE=InnoDB;

-- Phase 3: RAG 知识库
CREATE TABLE IF NOT EXISTS kb_document (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    title           VARCHAR(255)    NOT NULL,
    category        VARCHAR(32),
    access_level    VARCHAR(16)     NOT NULL DEFAULT 'INTERNAL',
    current_version INT             NOT NULL DEFAULT 1,
    status          TINYINT         NOT NULL DEFAULT 1,
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_category (category),
    KEY idx_status (status)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS kb_chunk (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    document_id     BIGINT          NOT NULL,
    version         INT             NOT NULL DEFAULT 1,
    chunk_no        INT             NOT NULL,
    content         TEXT            NOT NULL,
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_doc_ver (document_id, version),
    FULLTEXT KEY ft_content (content) WITH PARSER ngram
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS kb_reference (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ask_id          VARCHAR(64)     NOT NULL,
    chunk_id        BIGINT          NOT NULL,
    document_id     BIGINT          NOT NULL,
    version         INT             NOT NULL,
    rank_pos        INT             NOT NULL,
    relevance_score DECIMAL(5,4)    NOT NULL DEFAULT 0,
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ask (ask_id),
    KEY idx_chunk (chunk_id)
) ENGINE=InnoDB;

-- =============================================================
-- Phase 4: 事件总线 (Transactional Outbox + Analytics)
-- =============================================================

CREATE TABLE IF NOT EXISTS outbox_event (
    id                BIGINT          NOT NULL AUTO_INCREMENT,
    aggregate_type    VARCHAR(32)     NOT NULL,
    aggregate_id      VARCHAR(64)     NOT NULL,
    event_type        VARCHAR(64)     NOT NULL,
    routing_key       VARCHAR(128)    NOT NULL,
    payload           JSON            NOT NULL,
    status            TINYINT         NOT NULL DEFAULT 0,
    attempts          INT             NOT NULL DEFAULT 0,
    next_attempt_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_error        VARCHAR(512),
    created_at        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at      DATETIME,
    PRIMARY KEY (id),
    KEY idx_status_next (status, next_attempt_at),
    KEY idx_aggregate (aggregate_type, aggregate_id),
    KEY idx_created (created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS event_analytics (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    event_type      VARCHAR(64)     NOT NULL,
    aggregate_type  VARCHAR(32)     NOT NULL,
    actor_id        BIGINT,
    actor_role      VARCHAR(32),
    dimension1      VARCHAR(64),
    dimension2      VARCHAR(64),
    metric_value    DECIMAL(18,4),
    aggregate_id    VARCHAR(64),
    payload         JSON,
    occurred_at     DATETIME        NOT NULL,
    received_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_event_type (event_type, occurred_at),
    KEY idx_actor (actor_id, actor_role),
    KEY idx_aggregate (aggregate_type, aggregate_id),
    KEY idx_occurred (occurred_at)
) ENGINE=InnoDB;

-- 演示账号 (密码统一 123456)
-- BCrypt cost 10 生成的 hash (Spring Security 6.x 兼容)
INSERT IGNORE INTO sys_user (username, password, real_name, email, role, status, expertise) VALUES
('admin', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '系统管理员', 'admin@platform.com', 'ADMIN', 1, NULL),
('agent', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '处理人员-网络', 'agent@platform.com', 'AGENT', 1, 'network,hardware'),
('agent2', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '处理人员-软件', 'agent2@platform.com', 'AGENT', 1, 'software,account'),
('user', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '普通用户', 'user@platform.com', 'USER', 1, NULL);

-- Phase 3: 知识库初始文档
INSERT IGNORE INTO kb_document (id, title, category, access_level, current_version, status) VALUES
(1, 'VPN 连接故障排查手册',         'NETWORK',  'PUBLIC',    1, 1),
(2, '打印机卡纸自助恢复指南',         'HARDWARE', 'PUBLIC',    1, 1),
(3, '账号密码重置流程',             'ACCOUNT',  'INTERNAL',  1, 1),
(4, '企业微信客户端常见问题',         'SOFTWARE', 'PUBLIC',    1, 1),
(5, '内网代理与远程办公规范 (管理员)', 'NETWORK',  'ADMIN',     1, 1);

INSERT IGNORE INTO kb_chunk (document_id, version, chunk_no, content) VALUES
(1, 1, 1, 'VPN 客户端登录失败时, 首先检查网络连接: 打开浏览器访问公司官网, 确认本地网络可达。'),
(1, 1, 2, 'VPN 认证错误通常由证书过期或密码错误导致。重置 AD 域密码后, 需在 VPN 客户端的设置中重新输入密码, 而非使用记住的旧密码。'),
(1, 1, 3, '若长时间不使用 VPN 客户端会自动断开。建议在出差前手动测试一次 VPN 连通性, 避免临行前才发现问题。'),
(2, 1, 1, '打印机卡纸时, 请先关闭电源, 打开前盖板, 顺着出纸方向缓慢抽出卡住的纸张, 切勿反向硬拉以免撕碎纸张。'),
(2, 1, 2, '如果打印机反复卡纸, 请检查纸张规格是否符合要求: A4 70-80g 普通纸, 避免使用受潮或卷曲的纸张。'),
(2, 1, 3, '墨盒/碳粉指示灯闪烁表示耗材即将耗尽, 请联系行政部领取新耗材, 自行更换前请参考打印机盖板内侧的型号说明。'),
(3, 1, 1, '忘记密码的员工可通过企业微信扫码进入自助重置流程, 系统会向预留手机号发送验证码。'),
(3, 1, 2, '如手机号已变更或失效, 请本人携带工牌到 IT 服务台 (A 座 12 楼) 进行人工核验重置, 不可代办。'),
(3, 1, 3, '新员工入职账号默认密码为工号后六位, 首次登录后必须修改密码且长度不小于 8 位、包含大小写字母与数字。'),
(4, 1, 1, '企业微信无法启动多数是缓存损坏导致, 关闭客户端后删除 %AppData%\\Tencent\\WXWork 目录再重启即可。'),
(4, 1, 2, '消息发送失败时先检查网络代理设置: 设置 -> 网络 -> 代理, 取消勾选不必要的代理, 关闭后重试。'),
(5, 1, 1, '管理员在为用户配置远程办公时, 必须在堡垒机系统内分配独立账号并设置 MFA, 禁止共享账号。'),
(5, 1, 2, '内网代理服务器每季度轮换一次访问凭证, 凭证通过加密邮件发送给部门接口人, 24 小时内必须更新到本地。');