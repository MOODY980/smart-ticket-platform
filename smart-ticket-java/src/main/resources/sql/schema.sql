-- =============================================================
-- 智能工单与企业知识助手平台 - 数据库初始化脚本
-- Phase 1: 工单核心表 + RBAC + 状态历史
-- =============================================================

CREATE DATABASE IF NOT EXISTS smart_ticket
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE smart_ticket;

-- -------------------------------------------------------------
-- 用户表
-- -------------------------------------------------------------
DROP TABLE IF EXISTS sys_user;
CREATE TABLE sys_user (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    username        VARCHAR(64)     NOT NULL COMMENT '登录名',
    password        VARCHAR(255)    NOT NULL COMMENT 'BCrypt 密码',
    real_name       VARCHAR(64)             COMMENT '真实姓名',
    email           VARCHAR(128)            COMMENT '邮箱',
    phone           VARCHAR(20)             COMMENT '手机号',
    role            VARCHAR(32)     NOT NULL COMMENT '角色: ADMIN/AGENT/USER',
    status          TINYINT         NOT NULL DEFAULT 1 COMMENT '1=启用 0=禁用',
    expertise       VARCHAR(255)            COMMENT '处理人专长(逗号分隔), 如: network,hardware',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
) ENGINE=InnoDB COMMENT='用户表';

-- -------------------------------------------------------------
-- 工单表
-- -------------------------------------------------------------
DROP TABLE IF EXISTS ticket;
CREATE TABLE ticket (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ticket_no       VARCHAR(32)     NOT NULL COMMENT '工单编号 T+yyyyMMdd+xxxx',
    title           VARCHAR(255)    NOT NULL COMMENT '标题',
    description     TEXT                     COMMENT '问题描述',
    priority        VARCHAR(16)     NOT NULL DEFAULT 'MEDIUM' COMMENT 'HIGH/MEDIUM/LOW',
    status          VARCHAR(16)     NOT NULL DEFAULT 'NEW' COMMENT 'NEW/ASSIGNED/REASSIGNED/PROCESSING/CLOSED',
    category        VARCHAR(64)             COMMENT '工单分类(预留 Phase 2)',
    submitter_id    BIGINT          NOT NULL COMMENT '提交人',
    assignee_id     BIGINT                   COMMENT '当前处理人',
    sla_deadline    DATETIME                COMMENT 'SLA 截止时间',
    closed_at       DATETIME                COMMENT '关闭时间',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_no (ticket_no),
    KEY idx_status (status),
    KEY idx_assignee (assignee_id),
    KEY idx_submitter (submitter_id)
) ENGINE=InnoDB COMMENT='工单表';

-- -------------------------------------------------------------
-- 工单状态历史表 (核心: 完整追踪流转链路)
-- -------------------------------------------------------------
DROP TABLE IF EXISTS ticket_status_history;
CREATE TABLE ticket_status_history (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ticket_id       BIGINT          NOT NULL COMMENT '工单 ID',
    from_status     VARCHAR(16)             COMMENT '原状态',
    to_status       VARCHAR(16)     NOT NULL COMMENT '新状态',
    action          VARCHAR(32)     NOT NULL COMMENT '动作: CREATE/ASSIGN/REASSIGN/PROCESS/CLOSE',
    operator_id     BIGINT          NOT NULL COMMENT '操作人',
    operator_role   VARCHAR(32)     NOT NULL COMMENT '操作人角色',
    from_assignee   BIGINT                   COMMENT '原处理人',
    to_assignee     BIGINT                   COMMENT '新处理人',
    remark          VARCHAR(512)            COMMENT '备注',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ticket (ticket_id),
    KEY idx_created (created_at)
) ENGINE=InnoDB COMMENT='工单状态历史表';

-- -------------------------------------------------------------
-- 工单评论 / 回复表
-- -------------------------------------------------------------
DROP TABLE IF EXISTS ticket_comment;
CREATE TABLE ticket_comment (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ticket_id       BIGINT          NOT NULL,
    user_id         BIGINT          NOT NULL,
    content         TEXT            NOT NULL,
    is_internal     TINYINT         NOT NULL DEFAULT 0 COMMENT '1=内部备注 0=对外可见',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_ticket (ticket_id)
) ENGINE=InnoDB COMMENT='工单评论表';

-- =============================================================
-- Phase 3: RAG 知识库
-- =============================================================

-- -------------------------------------------------------------
-- 知识库文档元数据
-- -------------------------------------------------------------
DROP TABLE IF EXISTS kb_document;
CREATE TABLE kb_document (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    title           VARCHAR(255)    NOT NULL COMMENT '文档标题',
    category        VARCHAR(32)             COMMENT 'NETWORK/HARDWARE/SOFTWARE/ACCOUNT/OTHER',
    access_level    VARCHAR(16)     NOT NULL DEFAULT 'INTERNAL' COMMENT 'PUBLIC/INTERNAL/ADMIN',
    current_version INT             NOT NULL DEFAULT 1 COMMENT '当前激活版本号',
    status          TINYINT         NOT NULL DEFAULT 1 COMMENT '1=启用 0=禁用',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted         TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_category (category),
    KEY idx_status (status)
) ENGINE=InnoDB COMMENT='知识库文档元数据';

-- -------------------------------------------------------------
-- 知识库切片 (chunk) - Phase 3 简化: MySQL 全文索引 + LIKE
-- -------------------------------------------------------------
DROP TABLE IF EXISTS kb_chunk;
CREATE TABLE kb_chunk (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    document_id     BIGINT          NOT NULL,
    version         INT             NOT NULL DEFAULT 1,
    chunk_no        INT             NOT NULL,
    content         TEXT            NOT NULL,
    question_variants TEXT(1000)             COMMENT 'Phase 6: 同义词/口语化问法变体',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_doc_ver (document_id, version),
    FULLTEXT KEY ft_content (content) WITH PARSER ngram
) ENGINE=InnoDB COMMENT='知识库切片';

-- -------------------------------------------------------------
-- 知识库引用 (LLM 输出引用)
-- -------------------------------------------------------------
DROP TABLE IF EXISTS kb_reference;
CREATE TABLE kb_reference (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    ask_id          VARCHAR(64)     NOT NULL COMMENT '本次问答 trace_id (UUID)',
    chunk_id        BIGINT          NOT NULL,
    document_id     BIGINT          NOT NULL,
    version         INT             NOT NULL,
    rank_pos        INT             NOT NULL COMMENT '引用排名 1/2/3',
    relevance_score DECIMAL(5,4)    NOT NULL DEFAULT 0 COMMENT '检索得分',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ask (ask_id),
    KEY idx_chunk (chunk_id)
) ENGINE=InnoDB COMMENT='知识库引用';

-- =============================================================
-- Phase 4: 事件总线 (Transactional Outbox + Analytics)
-- =============================================================

-- -------------------------------------------------------------
-- 事务性 Outbox 表 (同事务写入, 由 OutboxRelay 投递到 RabbitMQ)
-- -------------------------------------------------------------
DROP TABLE IF EXISTS outbox_event;
CREATE TABLE outbox_event (
    id                BIGINT          NOT NULL AUTO_INCREMENT,
    aggregate_type    VARCHAR(32)     NOT NULL COMMENT '聚合类型: ticket / knowledge',
    aggregate_id      VARCHAR(64)     NOT NULL COMMENT '聚合根 ID (工单号 / askId)',
    event_type        VARCHAR(64)     NOT NULL COMMENT '领域事件类型: TicketCreated / RagAsked ...',
    routing_key       VARCHAR(128)    NOT NULL COMMENT 'RabbitMQ routing key',
    payload           JSON            NOT NULL COMMENT '事件载荷 (JSON 字符串)',
    status            TINYINT         NOT NULL DEFAULT 0 COMMENT '0=pending 1=published 2=failed',
    attempts          INT             NOT NULL DEFAULT 0 COMMENT '投递尝试次数',
    next_attempt_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可重试时间',
    last_error        VARCHAR(512)            COMMENT '最后一次失败原因',
    created_at        DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at      DATETIME                COMMENT '成功投递时间',
    PRIMARY KEY (id),
    KEY idx_status_next (status, next_attempt_at),
    KEY idx_aggregate (aggregate_type, aggregate_id),
    KEY idx_created (created_at)
) ENGINE=InnoDB COMMENT='事务性 Outbox 表';

-- -------------------------------------------------------------
-- 事件分析宽表 (下游 Consumer 写入, 简化版数仓)
-- -------------------------------------------------------------
DROP TABLE IF EXISTS event_analytics;
CREATE TABLE event_analytics (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    event_type      VARCHAR(64)     NOT NULL COMMENT '事件类型',
    aggregate_type  VARCHAR(32)     NOT NULL,
    actor_id        BIGINT                   COMMENT '操作人 ID',
    actor_role      VARCHAR(32)             COMMENT '操作人角色',
    dimension1      VARCHAR(64)             COMMENT '维度1: 类目/状态/类别',
    dimension2      VARCHAR(64)             COMMENT '维度2: 备用维度',
    metric_value    DECIMAL(18,4)           COMMENT '度量: 耗时/分数',
    aggregate_id    VARCHAR(64)             COMMENT '聚合根 ID',
    payload         JSON                    COMMENT '原始载荷',
    occurred_at     DATETIME        NOT NULL COMMENT '事件发生时间',
    received_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'Consumer 落库时间',
    PRIMARY KEY (id),
    KEY idx_event_type (event_type, occurred_at),
    KEY idx_actor (actor_id, actor_role),
    KEY idx_aggregate (aggregate_type, aggregate_id),
    KEY idx_occurred (occurred_at)
) ENGINE=InnoDB COMMENT='事件分析宽表';
