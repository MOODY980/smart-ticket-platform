package com.platform.ticket.event;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 事件分析宽表实体.
 * 由 AnalyticsConsumer 从 RabbitMQ 拉取事件后写入,
 * 提供面向运营 / 仪表盘的查询视图.
 */
@Data
@TableName("event_analytics")
public class EventAnalytics {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String eventType;
    private String aggregateType;
    private Long actorId;
    private String actorRole;

    /** 维度1: 类目 / 状态 / 类别 */
    private String dimension1;

    /** 维度2: 备用维度 */
    private String dimension2;

    /** 度量: 耗时 / 分数 */
    private BigDecimal metricValue;

    /** 聚合根 ID */
    private String aggregateId;

    /** 原始事件载荷 */
    private String payload;

    /** 业务发生时间 */
    private LocalDateTime occurredAt;

    /** Consumer 落库时间 */
    private LocalDateTime receivedAt;
}