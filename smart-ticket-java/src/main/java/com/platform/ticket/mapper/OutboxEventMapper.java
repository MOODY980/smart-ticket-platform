package com.platform.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.platform.ticket.event.OutboxEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OutboxEventMapper extends BaseMapper<OutboxEvent> {

    /**
     * 拉取可投递的 outbox 记录 (status=pending 且 next_attempt_at <= now),
     * 按 id 升序, 限制 batch-size, 锁定行 (SKIP LOCKED 兼容 MySQL 8.0+).
     *
     * 并发安全: 多实例部署时每个 relay 仅获取未被其他事务锁住的行，
     * 防止同一行被并发 publish。FOR UPDATE SKIP LOCKED 是 MySQL 8 的标准做法。
     */
    @Select("""
        SELECT id, aggregate_type AS aggregateType, aggregate_id AS aggregateId,
               event_type AS eventType, routing_key AS routingKey,
               payload, status, attempts, next_attempt_at AS nextAttemptAt,
               last_error AS lastError, created_at AS createdAt, published_at AS publishedAt
          FROM outbox_event
         WHERE status = 0
           AND next_attempt_at <= #{now}
         ORDER BY id ASC
         LIMIT #{batchSize}
         FOR UPDATE SKIP LOCKED
    """)
    List<OutboxEvent> selectPendingBatch(@Param("now") LocalDateTime now,
                                         @Param("batchSize") int batchSize);

    /**
     * 标记已成功投递.
     */
    @Update("""
        UPDATE outbox_event
           SET status = 1, published_at = #{publishedAt}, last_error = NULL
         WHERE id = #{id}
    """)
    int markPublished(@Param("id") Long id, @Param("publishedAt") LocalDateTime publishedAt);

    /**
     * 投递失败: attempts + 1, 计算下次可重试时间, 记录错误.
     */
    @Update("""
        UPDATE outbox_event
           SET attempts = attempts + 1,
               last_error = #{lastError},
               next_attempt_at = #{nextAttemptAt},
               status = CASE WHEN attempts + 1 >= #{maxAttempts} THEN 2 ELSE 0 END
         WHERE id = #{id}
    """)
    int markFailed(@Param("id") Long id,
                   @Param("lastError") String lastError,
                   @Param("nextAttemptAt") LocalDateTime nextAttemptAt,
                   @Param("maxAttempts") int maxAttempts);

    /**
     * 统计待处理事件数 (用于监控 / Prometheus Gauge).
     */
    @Select("SELECT COUNT(*) FROM outbox_event WHERE status = 0")
    long countPending();

    /**
     * 统计永久失败事件数 (status=2).
     */
    @Select("SELECT COUNT(*) FROM outbox_event WHERE status = 2")
    long countFailed();

    /**
     * 最老未投递事件的存活秒数 (无 pending 时返回 0).
     * 用于 outbox.oldest.pending.age Gauge, 反映队列堆积严重程度.
     */
    @Select("""
        SELECT COALESCE(TIMESTAMPDIFF(SECOND, MIN(created_at), NOW()), 0)
          FROM outbox_event
         WHERE status = 0
    """)
    long oldestPendingSeconds();

    /**
     * 按 aggregateId 查询事件 (供 e2e 验证).
     */
    @Select("""
        SELECT id, aggregate_type AS aggregateType, aggregate_id AS aggregateId,
               event_type AS eventType, routing_key AS routingKey,
               payload, status, attempts, next_attempt_at AS nextAttemptAt,
               last_error AS lastError, created_at AS createdAt, published_at AS publishedAt
          FROM outbox_event
         WHERE aggregate_id = #{aggregateId}
         ORDER BY id ASC
    """)
    List<OutboxEvent> selectByAggregateId(@Param("aggregateId") String aggregateId);
}