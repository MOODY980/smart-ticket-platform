package com.platform.ticket.knowledge;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "knowledge")
public class KnowledgeProperties {
    private Ollama ollama = new Ollama();
    private Retrieval retrieval = new Retrieval();
    private Mock mock = new Mock();
    private Search search = new Search();
    private Embedding embedding = new Embedding();
    private String systemPrompt;

    @Data
    public static class Ollama {
        private String baseUrl = "http://localhost:11434";
        private String model = "qwen2.5:7b";
        private int timeoutMs = 30000;
    }

    @Data
    public static class Retrieval {
        private int topK = 4;
        private double minScore = 0.0;
    }

    /** Phase 3 Mock LLM 开关 */
    @Data
    public static class Mock {
        private boolean enabled = false;
    }

    /** Phase 5: ES 检索配置 */
    @Data
    public static class Search {
        private boolean enabled = false;
        private String indexName = "kb_chunk";
        private int bm25Size = 50;
        private String defaultAnalyzer = "standard";
    }

    /** Phase 6: Ollama embedding 配置 */
    @Data
    public static class Embedding {
        private String baseUrl = "http://localhost:11434";
        private String model = "nomic-embed-text";
        private int dimension = 768;
        private int timeoutMs = 30000;
        private int batchSize = 32;
    }
}