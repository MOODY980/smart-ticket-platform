package com.platform.ticket.knowledge.search;

import com.platform.ticket.knowledge.KnowledgeProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * Phase 6: Ollama embedding HTTP 客户端 (静态工具类).
 *
 * KbSearchService 需要在 KNN 通道中查询问句向量，
 * 但 KbSearchService 是单例服务，不能注入 RestTemplate。
 * 故单独封装一个静态工具类，通过 Spring RestClient 构建.
 */
@Slf4j
public class OllamaEmbeddingHttpClient {

    private static volatile RestClient client;
    private static volatile String currentBaseUrl;

    private OllamaEmbeddingHttpClient() {}

    public static synchronized float[] embed(String text, KnowledgeProperties props) {
        if (text == null || text.isBlank()) return zeroVector(props);

        RestClient rc = getOrCreate(props);
        EmbedRequest req = new EmbedRequest(props.getEmbedding().getModel(), text);

        try {
            EmbedResponse resp = rc.post()
                    .uri("/api/embeddings")
                    .body(req)
                    .retrieve()
                    .body(EmbedResponse.class);
            if (resp != null && resp.embedding != null) {
                return toFloatArray(resp.embedding, props);
            }
        } catch (Exception e) {
            log.warn("[EMBED_HTTP] embed 失败 ({}): {}",
                    text.length() > 20 ? text.substring(0, 20) : text,
                    e.getMessage());
        }
        return zeroVector(props);
    }

    private static synchronized RestClient getOrCreate(KnowledgeProperties props) {
        String base = props.getEmbedding().getBaseUrl();
        if (client == null || !base.equals(currentBaseUrl)) {
            client = RestClient.builder()
                    .baseUrl(base)
                    .defaultHeader("Content-Type", "application/json")
                    .build();
            currentBaseUrl = base;
            log.debug("[EMBED_HTTP] RestClient 已创建, baseUrl={}", base);
        }
        return client;
    }

    private static float[] toFloatArray(List<Number> numbers, KnowledgeProperties props) {
        if (numbers == null) return zeroVector(props);
        float[] arr = new float[numbers.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = numbers.get(i).floatValue();
        }
        return arr;
    }

    private static float[] zeroVector(KnowledgeProperties props) {
        return new float[props.getEmbedding().getDimension()];
    }

    record EmbedRequest(String model, String prompt) {}
    record EmbedResponse(String model, List<Number> embedding) {}
}
