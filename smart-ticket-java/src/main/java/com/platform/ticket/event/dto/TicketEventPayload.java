package com.platform.ticket.event.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.platform.ticket.event.DomainEvent;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;

/**
 * 工单事件载荷.
 * 字段命名使用 camelCase, 序列化时由 ObjectMapper 转为 snake_case-friendly JSON.
 */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
@SuperBuilder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TicketEventPayload extends DomainEvent {

    /** 工单 ID (数字主键) */
    private Long ticketId;

    /** 工单号 (业务编号) */
    private String ticketNo;

    /** 工单标题 */
    private String title;

    /** 优先级 */
    private String priority;

    /** 类别 (Phase 2 输出) */
    private String category;

    /** 原状态 (CREATE 时为空) */
    private String fromStatus;

    /** 新状态 */
    private String toStatus;

    /** 动作 (CREATE/ASSIGN/REASSIGN/PROCESS/CLOSE) */
    private String action;

    /** 原处理人 */
    private Long fromAssignee;

    /** 新处理人 */
    private Long toAssignee;

    /** SLA 截止时间 */
    private String slaDeadline;

    /** 关单耗时 (ms, 仅 CLOSE 事件填充) */
    private BigDecimal turnaroundMs;

    /** 备注 */
    private String remark;
}