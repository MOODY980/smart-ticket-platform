package com.platform.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.platform.ticket.event.EventAnalytics;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface EventAnalyticsMapper extends BaseMapper<EventAnalytics> {

    /**
     * 按 event_type 统计 (供 e2e 验证).
     */
    @Select("SELECT event_type AS eventType, COUNT(*) AS cnt FROM event_analytics GROUP BY event_type")
    List<EventTypeCount> countByEventType();

    /**
     * 拉取最近 N 条 (供 e2e 验证).
     */
    @Select("""
        SELECT id, event_type AS eventType, aggregate_type AS aggregateType,
               actor_id AS actorId, actor_role AS actorRole,
               dimension1, dimension2, metric_value AS metricValue,
               aggregate_id AS aggregateId, payload,
               occurred_at AS occurredAt, received_at AS receivedAt
          FROM event_analytics
         ORDER BY id DESC
         LIMIT #{limit}
    """)
    List<EventAnalytics> selectRecent(@Param("limit") int limit);

    /**
     * 按 aggregateId 查询 (供 e2e 验证单条事件).
     */
    @Select("""
        SELECT id, event_type AS eventType, aggregate_type AS aggregateType,
               actor_id AS actorId, actor_role AS actorRole,
               dimension1, dimension2, metric_value AS metricValue,
               aggregate_id AS aggregateId, payload,
               occurred_at AS occurredAt, received_at AS receivedAt
          FROM event_analytics
         WHERE aggregate_id = #{aggregateId}
         ORDER BY id DESC
    """)
    List<EventAnalytics> selectByAggregateId(@Param("aggregateId") String aggregateId);

    /**
     * 全表计数 (供 e2e 验证).
     */
    @Select("SELECT COUNT(*) FROM event_analytics")
    long countAll();

    class EventTypeCount {
        public String eventType;
        public Long cnt;
    }
}