package com.platform.ticket.event;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.time.LocalDateTime;

/**
 * 领域事件抽象基类.
 * 所有写入 outbox_event 的载荷都必须继承该类, 以便统一序列化.
 */
@Data
@NoArgsConstructor
@SuperBuilder
public abstract class DomainEvent {

    /** 事件类型 (e.g. TicketCreated, TicketAssigned, RagAsked) */
    private String eventType;

    /** 聚合类型 (e.g. ticket, knowledge) */
    private String aggregateType;

    /** 聚合根 ID (工单号 / askId) */
    private String aggregateId;

    /** 事件发生时间 (业务时间, 非入库时间) */
    private LocalDateTime occurredAt;

    /** 操作人 ID, 匿名事件可为空 */
    private Long actorId;

    /** 操作人角色 (ADMIN / AGENT / USER / SYSTEM) */
    private String actorRole;
}