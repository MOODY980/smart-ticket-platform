package com.platform.ticket.event;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Outbox 表实体.
 * 对应 outbox_event 表, 由 OutboxWriter 在业务事务中插入,
 * 由 OutboxRelay 轮询并投递到 RabbitMQ.
 */
@Data
@TableName("outbox_event")
public class OutboxEvent {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 聚合类型: ticket / knowledge */
    private String aggregateType;

    /** 聚合根 ID (工单号 / askId) */
    private String aggregateId;

    /** 事件类型: TicketCreated / RagAsked ... */
    private String eventType;

    /** RabbitMQ routing key */
    private String routingKey;

    /** 事件载荷 (JSON 字符串) */
    private String payload;

    /** 投递状态 (0=pending 1=published 2=failed) */
    private Integer status;

    /** 已尝试投递次数 */
    private Integer attempts;

    /** 下次可重试时间 (用于退避) */
    private LocalDateTime nextAttemptAt;

    /** 最后一次失败原因 */
    private String lastError;

    private LocalDateTime createdAt;

    private LocalDateTime publishedAt;

    public OutboxStatus statusEnum() {
        return OutboxStatus.of(status == null ? 0 : status);
    }
}