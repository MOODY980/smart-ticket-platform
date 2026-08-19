package com.platform.ticket.event;

import com.platform.ticket.event.OutboxStatus;
import com.platform.ticket.mapper.OutboxEventMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * OutboxRelay 单元测试.
 * 用 Mockito 验证:
 *   1. 拉取批次 -> 调用 rabbitTemplate.convertAndSend -> markPublished (ack 路径)
 *   2. nack 路径 -> markFailed, attempts+1, next_attempt_at 推后
 *   3. 异常路径 -> markFailed, 不会 markPublished
 *   4. 空批次 -> 不调用 rabbitTemplate
 *   5. 禁用时 -> 不拉取
 */
@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    @Mock OutboxEventMapper outboxMapper;
    @Mock org.springframework.amqp.rabbit.core.RabbitTemplate rabbitTemplate;

    OutboxRelayProperties props;
    OutboxRelay relay;
    MeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        props = new OutboxRelayProperties();
        props.setEnabled(true);
        props.setPollIntervalMs(5000);
        props.setBatchSize(50);
        props.setMaxAttempts(3);
        props.setBaseBackoffSeconds(5);
        meterRegistry = new SimpleMeterRegistry();
        relay = new OutboxRelay(outboxMapper, rabbitTemplate, props, meterRegistry);
        // 触发 ContextRefreshedEvent 让指标注册, 实际通过手动调用
        // (避免在单元测试中引入 Spring 上下文)
        relay.registerMetrics();
        org.mockito.Mockito.lenient().when(rabbitTemplate.getExchange()).thenReturn("ticket-events");
    }

    @Test
    void shouldPublishAckAndMarkPublished() {
        OutboxEvent row = sample(101L, "ticket.created", "T202608170001", 0);
        when(outboxMapper.selectPendingBatch(any(LocalDateTime.class), eq(50)))
                .thenReturn(List.of(row));

        // 通过 doAnswer 触发 future complete (使用 rabbitTemplate.send 直接发送 Message)
        org.mockito.Mockito.doAnswer(inv -> {
            org.springframework.amqp.rabbit.connection.CorrelationData arg =
                    inv.getArgument(3);
            arg.getFuture().complete(new org.springframework.amqp.rabbit.connection.CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(
                anyString(), anyString(),
                any(org.springframework.amqp.core.Message.class),
                any(org.springframework.amqp.rabbit.connection.CorrelationData.class));

        int sent = relay.drainOnce();

        assertThat(sent).isEqualTo(1);
        verify(outboxMapper, times(1)).markPublished(eq(101L), any(LocalDateTime.class));
        verify(outboxMapper, never()).markFailed(anyLong(), anyString(), any(LocalDateTime.class), eq(3));
    }

    @Test
    void shouldMarkFailedOnNack() {
        OutboxEvent row = sample(102L, "ticket.assigned", "T202608170002", 1);
        when(outboxMapper.selectPendingBatch(any(LocalDateTime.class), eq(50)))
                .thenReturn(List.of(row));

        org.mockito.Mockito.doAnswer(inv -> {
            org.springframework.amqp.rabbit.connection.CorrelationData arg =
                    inv.getArgument(3);
            arg.getFuture().complete(new org.springframework.amqp.rabbit.connection.CorrelationData.Confirm(false, "queue-not-found"));
            return null;
        }).when(rabbitTemplate).send(
                anyString(), anyString(),
                any(org.springframework.amqp.core.Message.class),
                any(org.springframework.amqp.rabbit.connection.CorrelationData.class));

        int sent = relay.drainOnce();

        assertThat(sent).isEqualTo(0);
        ArgumentCaptor<LocalDateTime> nextAtCap = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(outboxMapper).markFailed(eq(102L), anyString(), nextAtCap.capture(), eq(3));
        verify(outboxMapper, never()).markPublished(anyLong(), any(LocalDateTime.class));
        assertThat(nextAtCap.getValue()).isAfter(LocalDateTime.now().minusSeconds(1));
    }

    @Test
    void shouldMarkFailedOnException() {
        OutboxEvent row = sample(103L, "knowledge.asked", "uuid-123", 0);
        when(outboxMapper.selectPendingBatch(any(LocalDateTime.class), eq(50)))
                .thenReturn(List.of(row));

        org.mockito.Mockito.doThrow(new org.springframework.amqp.AmqpException("connection-refused"))
                .when(rabbitTemplate).send(
                        anyString(), anyString(),
                        any(org.springframework.amqp.core.Message.class),
                        any(org.springframework.amqp.rabbit.connection.CorrelationData.class));

        int sent = relay.drainOnce();

        assertThat(sent).isEqualTo(0);
        verify(outboxMapper).markFailed(eq(103L), contains("exception:"),
                any(LocalDateTime.class), eq(3));
        verify(outboxMapper, never()).markPublished(anyLong(), any(LocalDateTime.class));
    }

    @Test
    void shouldNotInvokeRabbitWhenBatchEmpty() {
        when(outboxMapper.selectPendingBatch(any(LocalDateTime.class), eq(50)))
                .thenReturn(List.of());

        int sent = relay.drainOnce();

        assertThat(sent).isZero();
        verify(rabbitTemplate, never()).send(
                anyString(), anyString(),
                any(org.springframework.amqp.core.Message.class),
                any(org.springframework.amqp.rabbit.connection.CorrelationData.class));
        verify(outboxMapper, never()).markPublished(anyLong(), any(LocalDateTime.class));
    }

    @Test
    void shouldNotPollWhenDisabled() {
        props.setEnabled(false);
        // relay.poll() 内部先检查 enabled, 关闭时不应拉取
        relay.poll();
        verify(outboxMapper, never()).selectPendingBatch(any(LocalDateTime.class), anyInt());
    }

    @Test
    void shouldMarkFailedWhenNackReceived() {
        OutboxEvent row = sample(104L, "ticket.closed", "T202608170099", 1);
        when(outboxMapper.selectPendingBatch(any(LocalDateTime.class), eq(50)))
                .thenReturn(List.of(row));
        org.mockito.Mockito.doAnswer(inv -> {
            org.springframework.amqp.rabbit.connection.CorrelationData arg =
                    inv.getArgument(3);
            arg.getFuture().complete(new org.springframework.amqp.rabbit.connection.CorrelationData.Confirm(false, "broker-down"));
            return null;
        }).when(rabbitTemplate).send(
                anyString(), anyString(),
                any(org.springframework.amqp.core.Message.class),
                any(org.springframework.amqp.rabbit.connection.CorrelationData.class));

        relay.drainOnce();
        verify(outboxMapper, atLeastOnce()).markFailed(eq(104L), anyString(),
                any(LocalDateTime.class), eq(3));
    }

    private OutboxEvent sample(long id, String routingKey, String aggregateId, int attempts) {
        OutboxEvent row = new OutboxEvent();
        row.setId(id);
        row.setAggregateType(routingKey.startsWith("ticket") ? "ticket" : "knowledge");
        row.setAggregateId(aggregateId);
        row.setEventType("X");
        row.setRoutingKey(routingKey);
        row.setPayload("{\"eventType\":\"X\"}");
        row.setStatus(OutboxStatus.PENDING.code());
        row.setAttempts(attempts);
        row.setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }
}