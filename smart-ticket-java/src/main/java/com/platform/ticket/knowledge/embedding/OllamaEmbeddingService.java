package com.platform.ticket.knowledge.embedding;

import com.platform.ticket.knowledge.KnowledgeProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Phase 6: Ollama embedding 生成服务.
 *
 * 调用 Ollama /api/embeddings 接口，使用 nomic-embed-text 模型生成 768 维向量。
 *
 * - embed(text)       : 单条文本 → float[]
 * - embedBatch(texts) : 并发批量 (batchSize 并发) → List float[]
 * - embedAsync(texts) : 全异步，返回 CompletableFuture
 */
@Slf4j
@Service
public class OllamaEmbeddingService {

    private final KnowledgeProperties props;
    private final RestTemplate restTemplate;
    private final ExecutorService executor;

    public OllamaEmbeddingService(KnowledgeProperties props, RestTemplateBuilder builder) {
        this.props = props;
        this.restTemplate = builder
                .rootUri(props.getEmbedding().getBaseUrl())
                .setConnectTimeout(Duration.ofMillis(10_000))
                .setReadTimeout(Duration.ofMillis(props.getEmbedding().getTimeoutMs()))
                .build();
        this.executor = Executors.newFixedThreadPool(4);
        log.info("[EMBED] Ollama embedding service 初始化, model={}, dimension={}",
                props.getEmbedding().getModel(), props.getEmbedding().getDimension());
    }

    /**
     * 单条文本 embedding.
     *
     * @param text 输入文本 (chunk content)
     * @return float[] 向量，维度由配置决定
     */
    public float[] embed(String text) {
        if (text == null || text.isBlank()) {
            return zeroVector();
        }
        EmbedRequest req = new EmbedRequest(props.getEmbedding().getModel(), text);
        try {
            EmbedResponse resp = restTemplate.postForObject("/api/embeddings", req, EmbedResponse.class);
            if (resp != null && resp.embedding != null) {
                return toFloatArray(resp.embedding);
            }
        } catch (Exception e) {
            log.warn("[EMBED] 单条 embedding 失败: {}", e.getMessage());
        }
        return zeroVector();
    }

    /**
     * 批量 embedding (并发).
     *
     * @param texts 文本列表
     * @return 向量列表，顺序与输入一致，失败项返回零向量
     */
    public List<float[]> embedBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) return List.of();

        int batchSize = props.getEmbedding().getBatchSize();
        List<float[]> results = new ArrayList<>(texts.size());
        List<CompletableFuture<float[]>> futures = new ArrayList<>();

        for (String text : texts) {
            CompletableFuture<float[]> f = CompletableFuture.supplyAsync(() -> embed(text), executor);
            futures.add(f);
        }

        for (int i = 0; i < futures.size(); i++) {
            try {
                results.add(futures.get(i).join());
            } catch (Exception e) {
                log.warn("[EMBED] batch 第 {} 条失败: {}", i, e.getMessage());
                results.add(zeroVector());
            }
        }
        return results;
    }

    /** 同步批量 (串行，适合小块数据). */
    public List<float[]> embedSync(List<String> texts) {
        List<float[]> out = new ArrayList<>(texts.size());
        for (String t : texts) {
            out.add(embed(t));
        }
        return out;
    }

    public int dimension() {
        return props.getEmbedding().getDimension();
    }

    public boolean isHealthy() {
        try {
            restTemplate.getForObject("/api/version", String.class);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private float[] toFloatArray(List<Number> numbers) {
        float[] arr = new float[numbers.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = numbers.get(i).floatValue();
        }
        return arr;
    }

    private float[] zeroVector() {
        float[] z = new float[props.getEmbedding().getDimension()];
        // 零向量已经是默认值 0f
        return z;
    }

    // --- Ollama DTO ---

    public record EmbedRequest(String model, String prompt) {}

    public record EmbedResponse(String model, List<Number> embedding) {}
}
