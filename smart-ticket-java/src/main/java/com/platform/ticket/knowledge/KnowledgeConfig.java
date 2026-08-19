package com.platform.ticket.knowledge;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * Phase 3 RAG 配置: 启用 @ConfigurationProperties + 提供 Ollama RestClient Bean.
 *
 * 注意: RestClient 是 Spring 6.1 (随 spring-boot-starter-web 一同引入),
 * 不需要单独添加 spring-webflux 依赖.
 */
@Configuration
@EnableConfigurationProperties(KnowledgeProperties.class)
public class KnowledgeConfig {

    @Bean(name = "ollamaRestClient")
    public RestClient ollamaRestClient(KnowledgeProperties props) {
        return RestClient.builder()
                .baseUrl(props.getOllama().getBaseUrl())
                .defaultHeader("Content-Type", "application/json")
                .build();
    }
}