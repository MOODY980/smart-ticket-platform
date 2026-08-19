package com.platform.ticket.event;

import com.platform.ticket.mapper.OutboxEventMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.event.EventListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Outbox 投递器 (Outbox Relay).
 *
 * 每 poll-interval-ms 拉一批 status=pending 且 next_attempt_at<=now 的记录,
 * 投递到 RabbitMQ topic exchange, 等待 publisher confirm:
 *  - ack: 标记 published
 *  - nack: 增加 attempts, 计算下次可重试时间 (指数退避), 达到 max 标记 failed
 *
 * 并发安全: drainOnce 在事务中执行, SQL 使用 FOR UPDATE SKIP LOCKED,
 * 保证多实例部署时同一行不会被并发抢占.
 *
 * 可观测性: 注册 5 个 Micrometer 指标 (Counter / Gauge / Timer),
 * 暴露在 /actuator/prometheus.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final OutboxEventMapper outboxMapper;
    private final RabbitTemplate rabbitTemplate;
    private final OutboxRelayProperties props;
    private final MeterRegistry meterRegistry;

    private Counter publishSuccessCounter;
    private Counter publishFailureCounter;
    private Counter publishPermanentFailureCounter;
    private Timer relayCycleTimer;

    /** Gauge 的当前值缓存 (Micrometer Gauge 要求持有强引用). */
    private final AtomicLong pendingGaugeValue = new AtomicLong(0);
    private final AtomicLong failedGaugeValue = new AtomicLong(0);
    private final AtomicLong oldestPendingAgeValue = new AtomicLong(0);

    /**
     * ApplicationContext 加载完成后注册所有指标.
     * 用 @EventListener(ContextRefreshedEvent) 保证 MeterRegistry 已就绪.
     */
    @EventListener(ContextRefreshedEvent.class)
    public void registerMetrics() {
        publishSuccessCounter = Counter.builder("outbox.publish.success")
                .description("Outbox events successfully published to RabbitMQ")
                .register(meterRegistry);
        publishFailureCounter = Counter.builder("outbox.publish.failure")
                .description("Outbox publish failures (will retry)")
                .register(meterRegistry);
        publishPermanentFailureCounter = Counter.builder("outbox.publish.failed.permanent")
                .description("Outbox events that exhausted maxAttempts")
                .register(meterRegistry);
        relayCycleTimer = Timer.builder("outbox.relay.cycle")
                .description("Time spent in one full relay poll cycle")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(meterRegistry);

        Gauge.builder("outbox.pending", pendingGaugeValue, AtomicLong::doubleValue)
                .description("Number of pending outbox events (status=0)")
                .register(meterRegistry);
        Gauge.builder("outbox.failed", failedGaugeValue, AtomicLong::doubleValue)
                .description("Number of permanently failed outbox events (status=2)")
                .register(meterRegistry);
        Gauge.builder("outbox.oldest.pending.age", oldestPendingAgeValue, AtomicLong::doubleValue)
                .description("Age in seconds of the oldest pending outbox event")
                .register(meterRegistry);
    }

    /**
     * 定时轮询入口. Spring @Scheduled 间隔可被 outbox.relay.poll-interval-ms 覆盖.
     */
    @Scheduled(fixedDelayString = "${outbox.relay.poll-interval-ms:5000}")
    public void poll() {
        if (!props.isEnabled()) {
            return;
        }
        Timer.Sample sample = relayCycleTimer == null ? null : Timer.start(meterRegistry);
        try {
            drainOnce();
        } catch (Exception e) {
            log.error("OutboxRelay 轮询异常: {}", e.getMessage(), e);
        } finally {
            if (sample != null) {
                sample.stop(relayCycleTimer);
            }
            refreshGauges();
        }
    }

    /** 单轮投递 (测试可直接调用). 事务包裹保证 FOR UPDATE SKIP LOCKED 生效. */
    @Transactional
    public int drainOnce() {
        LocalDateTime now = LocalDateTime.now();
        List<OutboxEvent> batch = outboxMapper.selectPendingBatch(now, props.getBatchSize());
        if (batch.isEmpty()) {
            return 0;
        }
        log.info("OutboxRelay 拉取 {} 条待投递事件", batch.size());
        int sent = 0;
        for (OutboxEvent row : batch) {
            if (publish(row)) {
                sent++;
            }
        }
        return sent;
    }

    /**
     * 投递单条 outbox 记录.
     * 成功 -> markPublished; 失败 -> markFailed (并触发退避).
     */
    private boolean publish(OutboxEvent row) {
        CorrelationData cd = new CorrelationData(String.valueOf(row.getId()));
        try {
            MessageProperties msgProps = new MessageProperties();
            msgProps.setMessageId(String.valueOf(row.getId()));
            msgProps.setContentType(MessageProperties.CONTENT_TYPE_JSON);
            msgProps.setContentEncoding("UTF-8");
            msgProps.setHeader("eventType", row.getEventType());
            msgProps.setHeader("aggregateType", row.getAggregateType());
            msgProps.setHeader("aggregateId", row.getAggregateId());

            Message msg = MessageBuilder
                    .withBody(row.getPayload().getBytes(StandardCharsets.UTF_8))
                    .andProperties(msgProps)
                    .build();

            rabbitTemplate.send(rabbitTemplate.getExchange(), row.getRoutingKey(), msg, cd);

            CorrelationData.Confirm confirm = cd.getFuture().get(5, TimeUnit.SECONDS);
            if (confirm != null && confirm.isAck()) {
                outboxMapper.markPublished(row.getId(), LocalDateTime.now());
                incrementCounter(publishSuccessCounter);
                log.debug("Outbox 投递成功: id={} routing={}", row.getId(), row.getRoutingKey());
                return true;
            } else {
                String reason = confirm == null ? "no-confirm" : confirm.getReason();
                recordFailure(row, "nack: " + reason);
                incrementCounter(publishFailureCounter);
                return false;
            }
        } catch (Exception ex) {
            recordFailure(row, "exception: " + ex.getMessage());
            incrementCounter(publishFailureCounter);
            return false;
        }
    }

    private void incrementCounter(Counter c) {
        if (c != null) c.increment();
    }

    private void recordFailure(OutboxEvent row, String reason) {
        long backoffSec = computeBackoff(row.getAttempts() == null ? 0 : row.getAttempts());
        LocalDateTime nextAt = LocalDateTime.now().plus(Duration.ofSeconds(backoffSec));
        String truncated = reason == null ? "unknown" : (reason.length() > 480 ? reason.substring(0, 480) : reason);
        outboxMapper.markFailed(row.getId(), truncated, nextAt, props.getMaxAttempts());
        // 已达最大重试次数 markFailed 会把 status=2, 视为永久失败
        if ((row.getAttempts() == null ? 0 : row.getAttempts()) + 1 >= props.getMaxAttempts()) {
            incrementCounter(publishPermanentFailureCounter);
        }
        log.warn("Outbox 投递失败: id={} attempts={} nextAt={} reason={}",
                row.getId(), row.getAttempts(), nextAt, truncated);
    }

    /** 指数退避 (base * 2^attempts), 最大不超过 1 小时 */
    private long computeBackoff(int attempts) {
        long base = props.getBaseBackoffSeconds();
        long exp = base * (1L << Math.min(attempts, 8));
        return Math.min(exp, 3600L);
    }

    /**
     * 每轮 poll 结束后刷新 Gauge 缓存, 供 Prometheus 抓取.
     * 用独立方法而非 Gauge.supplier, 避免每次 scrape 都打 DB.
     */
    private void refreshGauges() {
        try {
            pendingGaugeValue.set(outboxMapper.countPending());
            failedGaugeValue.set(outboxMapper.countFailed());
            oldestPendingAgeValue.set(outboxMapper.oldestPendingSeconds());
        } catch (Exception e) {
            log.debug("Outbox Gauge 刷新失败: {}", e.getMessage());
        }
    }
}