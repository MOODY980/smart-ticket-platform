package com.platform.ticket.event;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "eventbus")
public class EventBusProperties {

    /** 主 topic exchange 名称 */
    private String exchange;

    /** 工单审计队列 */
    private String ticketQueue;

    /** 知识库分析队列 */
    private String knowledgeQueue;

    /** Phase 5: 知识库索引队列 (kb_chunk 变更) */
    private String knowledgeIndexQueue;

    /** 工单事件 routing key 前缀 */
    private String ticketRoutingPrefix;

    /** 知识事件 routing key 前缀 */
    private String knowledgeRoutingPrefix;
}