package com.platform.ticket.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.ticket.mapper.OutboxEventMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Outbox 写入器.
 *
 * 由业务 service 在同一个 @Transactional 中调用, 保证
 * 业务表 (ticket / kb_reference) 与 outbox_event 同写同回滚.
 *
 * 该组件本身不持有独立事务, 仅跟随调用方事务.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxWriter {

    private final OutboxEventMapper outboxMapper;
    private final ObjectMapper objectMapper;

    /**
     * 记录一条领域事件 (MUST: 与业务事务同写).
     *
     * @param event        已填充的领域事件 (eventType/aggregateType 必须已设置)
     * @param routingKey   routing key (e.g. ticket.created, knowledge.asked)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(DomainEvent event, String routingKey) {
        if (event == null || event.getEventType() == null || routingKey == null) {
            log.warn("OutboxWriter.record 跳过非法事件: event={} routingKey={}", event, routingKey);
            return;
        }
        OutboxEvent row = new OutboxEvent();
        row.setAggregateType(event.getAggregateType());
        row.setAggregateId(event.getAggregateId());
        row.setEventType(event.getEventType());
        row.setRoutingKey(routingKey);
        try {
            row.setPayload(objectMapper.writeValueAsString(event));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("事件序列化失败: " + event, e);
        }
        row.setStatus(OutboxStatus.PENDING.code());
        row.setAttempts(0);
        row.setNextAttemptAt(LocalDateTime.now());
        row.setCreatedAt(LocalDateTime.now());
        outboxMapper.insert(row);
        log.debug("Outbox 入库: type={} routing={} aggregate={}",
                event.getEventType(), routingKey, event.getAggregateId());
    }
}