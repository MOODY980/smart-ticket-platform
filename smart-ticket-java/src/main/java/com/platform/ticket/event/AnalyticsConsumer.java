package com.platform.ticket.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.ticket.event.dto.KnowledgeEventPayload;
import com.platform.ticket.event.dto.TicketEventPayload;
import com.platform.ticket.mapper.EventAnalyticsMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import com.rabbitmq.client.Channel;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

/**
 * 事件分析 Consumer.
 *
 * 监听 ticket.audit.q (routing=ticket.*) 与 knowledge.analytics.q (routing=knowledge.*),
 * 把每条消息落到 event_analytics 宽表.
 *
 * 接收 byte[] / String 然后自己 parse 是为了避免 Jackson2JsonMessageConverter
 * 因为 __TypeId__ 推断失败.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalyticsConsumer {

    private final EventAnalyticsMapper analyticsMapper;
    private final ObjectMapper objectMapper;

    @RabbitListener(queues = "${eventbus.ticket-queue}", containerFactory = "rabbitListenerContainerFactory")
    public void onTicketEvent(@Payload byte[] body,
                              @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                              Channel channel) throws IOException {
        try {
            String json = new String(body, StandardCharsets.UTF_8);
            JsonNode tree = objectMapper.readTree(json);
            TicketEventPayload ev = objectMapper.treeToValue(tree, TicketEventPayload.class);
            EventAnalytics row = toAnalyticsRow(ev.getEventType(), "ticket",
                    ev.getActorId(), ev.getActorRole(),
                    ev.getFromStatus(), ev.getToStatus(),
                    ev.getTurnaroundMs(),
                    ev.getAggregateId(),
                    tree);
            analyticsMapper.insert(row);
            channel.basicAck(tag, false);
            log.debug("ticket event -> analytics: type={} aggregateId={}", ev.getEventType(), ev.getAggregateId());
        } catch (Exception e) {
            log.error("ticket event processing failed, nack: {}", e.getMessage(), e);
            channel.basicNack(tag, false, false);
        }
    }

    @RabbitListener(queues = "${eventbus.knowledge-queue}", containerFactory = "rabbitListenerContainerFactory")
    public void onKnowledgeEvent(@Payload byte[] body,
                                 @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                                 Channel channel) throws IOException {
        try {
            String json = new String(body, StandardCharsets.UTF_8);
            JsonNode tree = objectMapper.readTree(json);
            KnowledgeEventPayload ev = objectMapper.treeToValue(tree, KnowledgeEventPayload.class);
            EventAnalytics row = toAnalyticsRow(ev.getEventType(), "knowledge",
                    ev.getActorId(), ev.getActorRole(),
                    ev.getCategory(), null,
                    ev.getLatencyMs() == null ? null : BigDecimal.valueOf(ev.getLatencyMs()),
                    ev.getAggregateId(),
                    tree);
            analyticsMapper.insert(row);
            channel.basicAck(tag, false);
            log.debug("knowledge event -> analytics: type={} askId={}", ev.getEventType(), ev.getAggregateId());
        } catch (Exception e) {
            log.error("knowledge event processing failed, nack: {}", e.getMessage(), e);
            channel.basicNack(tag, false, false);
        }
    }

    private EventAnalytics toAnalyticsRow(String eventType, String aggregateType,
                                          Long actorId, String actorRole,
                                          String dim1, String dim2,
                                          BigDecimal metricValue,
                                          String aggregateId,
                                          JsonNode rawPayload) {
        EventAnalytics row = new EventAnalytics();
        row.setEventType(eventType);
        row.setAggregateType(aggregateType);
        row.setActorId(actorId);
        row.setActorRole(actorRole);
        row.setDimension1(dim1);
        row.setDimension2(dim2);
        row.setMetricValue(metricValue);
        row.setAggregateId(aggregateId);
        row.setReceivedAt(LocalDateTime.now());
        row.setPayload(rawPayload == null ? "{}" : rawPayload.toString());
        row.setOccurredAt(parseOccurredAt(rawPayload));
        return row;
    }

    /** 从 payload 里抽出业务发生时间, 缺失则回退 now */
    private LocalDateTime parseOccurredAt(JsonNode tree) {
        if (tree == null) return LocalDateTime.now();
        JsonNode node = tree.get("occurredAt");
        if (node == null || node.isNull()) return LocalDateTime.now();
        try {
            return LocalDateTime.parse(node.asText());
        } catch (Exception ex) {
            return LocalDateTime.now();
        }
    }
}