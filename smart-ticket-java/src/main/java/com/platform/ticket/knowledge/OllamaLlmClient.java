package com.platform.ticket.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.ticket.knowledge.LlmDtos.ChatRequest;
import com.platform.ticket.knowledge.LlmDtos.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * Ollama HTTP 客户端 (调用本地 Ollama 服务 /api/chat).
 * Phase 3: 使用 Spring 6.1 RestClient (随 spring-boot-starter-web 一起提供, 避免 webflux)。
 *
 * 默认非 Primary. 当 knowledge.mock.enabled=true 时, MockLlmClient 会被标记 @Primary,
 * 否则本类作为默认 Bean.
 */
@Slf4j
@Component
public class OllamaLlmClient implements LlmProvider {

    private final KnowledgeProperties props;
    private final RestClient http;
    private final ObjectMapper om = new ObjectMapper();

    public OllamaLlmClient(KnowledgeProperties props,
                           @Qualifier("ollamaRestClient") RestClient http) {
        this.props = props;
        this.http = http;
    }

    @Override
    public String chat(String system, String user) {
        ChatRequest req = new ChatRequest(
                props.getOllama().getModel(),
                List.of(
                        new ChatRequest.Message("system", system),
                        new ChatRequest.Message("user", user)
                ),
                null
        );
        try {
            ChatResponse resp = http.post()
                    .uri("/api/chat")
                    .body(req)
                    .retrieve()
                    .body(ChatResponse.class);
            if (resp == null || resp.message == null) {
                throw new IllegalStateException("Ollama 返回为空");
            }
            log.debug("Ollama 调用完成, tokens={}, duration={}ns",
                    resp.evalCount, resp.totalDuration);
            return resp.message.content;
        } catch (org.springframework.web.client.HttpStatusCodeException ex) {
            log.error("Ollama 调用失败: {} - {}", ex.getStatusCode(), ex.getResponseBodyAsString());
            throw new IllegalStateException("LLM 调用失败: " + ex.getStatusCode(), ex);
        } catch (Exception ex) {
            log.error("Ollama 调用异常", ex);
            throw new IllegalStateException("LLM 调用异常: " + ex.getMessage(), ex);
        }
    }

    @Override
    public String modelName() {
        return props.getOllama().getModel();
    }
}