package com.platform.ticket.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Phase 4 + Phase 5: 事件总线 RabbitMQ 配置.
 *
 *  - exchange: ticket-events (topic, durable)
 *  - queue:    ticket.audit.q           binding key = ticket.*
 *  - queue:    knowledge.analytics.q    binding key = knowledge.asked
 *  - queue:    knowledge.indexed.q      binding key = knowledge.indexed (Phase 5)
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class RabbitConfig {

    private final EventBusProperties props;

    /** topic exchange */
    @Bean
    public TopicExchange ticketEventsExchange() {
        return new TopicExchange(props.getExchange(), true, false);
    }

    /** 工单审计队列 */
    @Bean
    public Queue ticketAuditQueue() {
        return new Queue(props.getTicketQueue(), true);
    }

    /** 知识库分析队列 (RagAsked 事件) */
    @Bean
    public Queue knowledgeAnalyticsQueue() {
        return new Queue(props.getKnowledgeQueue(), true);
    }

    /** Phase 5: 知识库索引队列 (kb_chunk 变更事件) */
    @Bean
    public Queue knowledgeIndexQueue() {
        return new Queue(props.getKnowledgeIndexQueue(), true);
    }

    @Bean
    public Binding ticketBinding(Queue ticketAuditQueue, TopicExchange ticketEventsExchange) {
        return BindingBuilder.bind(ticketAuditQueue)
                .to(ticketEventsExchange)
                .with(props.getTicketRoutingPrefix() + "*");
    }

    @Bean
    public Binding knowledgeBinding(Queue knowledgeAnalyticsQueue, TopicExchange ticketEventsExchange) {
        return BindingBuilder.bind(knowledgeAnalyticsQueue)
                .to(ticketEventsExchange)
                .with(props.getKnowledgeRoutingPrefix() + "asked");
    }

    @Bean
    public Binding knowledgeIndexBinding(Queue knowledgeIndexQueue, TopicExchange ticketEventsExchange) {
        return BindingBuilder.bind(knowledgeIndexQueue)
                .to(ticketEventsExchange)
                .with(props.getKnowledgeRoutingPrefix() + "indexed");
    }

    /** 序列化: payload -> JSON, 便于跨语言消费 */
    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    /**
     * 消费者侧的转换器: 我们手动构造 byte[] body (避免 Jackson 自动加 __TypeId__),
     * 所以 listener 端也用 SimpleMessageConverter 把原始 byte[] 透传给方法.
     */
    @Bean
    public MessageConverter rawBytesMessageConverter() {
        return new org.springframework.amqp.support.converter.SimpleMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, @Qualifier("jsonMessageConverter") MessageConverter converter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        template.setExchange(props.getExchange());
        template.setMandatory(true);
        return template;
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory, @Qualifier("rawBytesMessageConverter") MessageConverter converter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(converter);
        factory.setAcknowledgeMode(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(16);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }
}