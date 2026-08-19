package com.platform.ticket.knowledge.search;

import com.platform.ticket.knowledge.KnowledgeProperties;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.StringQuery;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Phase 5 + Phase 6: ES 检索服务.
 *
 * Phase 5: 纯 BM25 multi_match 检索
 * Phase 6: BM25 + KNN 向量双通道 + RRF(k=60) 融合
 *
 * 两种检索模式并行执行，结果按 RRF 融合打分排序，返回 topK.
 * ES 不可用时 isAvailable()=false，由 RetrieverService 降级到 MySQL FULLTEXT.
 *
 * 使用 StringQuery 避免 ES 8.10.x client Builder API 兼容性问题.
 */
@Slf4j
@Service
public class KbSearchService {

    private static final int RRF_K = 60;          // RRF 融合参数
    private static final int ES_SEARCH_SIZE = 50; // 通道内检索数量 (融合前)
    private static final int WARMUP_BATCH = 8;    // KNN 热身并发数

    private final ElasticsearchOperations operations;
    private final KnowledgeProperties props;

    @Getter
    private final String indexName;

    private volatile boolean available;

    public KbSearchService(ElasticsearchOperations operations, KnowledgeProperties props) {
        this.operations = operations;
        this.props = props;
        this.indexName = props.getSearch().getIndexName();
    }

    @Autowired(required = false)
    public void init() {
        if (!props.getSearch().isEnabled()) {
            this.available = false;
            log.info("[ES] knowledge.search.enabled=false, 跳过索引初始化 (fallback FULLTEXT).");
            return;
        }
        try {
            ensureIndex();
            this.available = true;
            log.info("[ES] 索引 {} 已就绪, 混合检索通道生效 (BM25+KNN+RRF).", indexName);
        } catch (Exception e) {
            this.available = false;
            log.warn("[ES] 索引初始化失败, fallback FULLTEXT: {}", e.getMessage());
        }
    }

    private void ensureIndex() {
        IndexCoordinates coords = IndexCoordinates.of(indexName);
        IndexOperations indexOps = operations.indexOps(coords);
        if (indexOps.exists()) {
            log.debug("[ES] 索引 {} 已存在.", indexName);
            return;
        }
        indexOps.create();
        indexOps.putMapping(KbChunkDoc.class);
        log.info("[ES] 创建索引 {} 并写入 mapping.", indexName);
    }

    public boolean isAvailable() {
        return available && props.getSearch().isEnabled();
    }

    public void index(KbChunkDoc doc) {
        operations.save(doc, IndexCoordinates.of(indexName));
    }

    public void bulkIndex(List<KbChunkDoc> docs) {
        if (docs == null || docs.isEmpty()) return;
        operations.save(docs, IndexCoordinates.of(indexName));
    }

    public long deleteByDocumentId(Long documentId) {
        String q = "{\"term\":{\"documentId\":" + documentId + "}}";
        var resp = operations.delete(new StringQuery(q), KbChunkDoc.class, IndexCoordinates.of(indexName));
        return resp == null ? 0L : resp.getDeleted();
    }

    public int rebuildAll(List<KbChunkDoc> all) {
        IndexCoordinates coords = IndexCoordinates.of(indexName);
        IndexOperations indexOps = operations.indexOps(coords);
        if (indexOps.exists()) {
            indexOps.delete();
        }
        indexOps.create();
        indexOps.putMapping(KbChunkDoc.class);
        if (all != null && !all.isEmpty()) {
            bulkIndex(all);
        }
        return all == null ? 0 : all.size();
    }

    /**
     * Phase 6: 混合检索 (BM25 + KNN → RRF 融合).
     *
     * @param q            问句
     * @param category     类目过滤 (null = 不限)
     * @param accessLevels 访问级别过滤 (null = 不限)
     * @param topK         返回数量
     * @return 检索结果列表 (含 RRF 融合分数)
     */
    public List<HybridSearchResult> hybridSearch(String q, String category,
                                                  Collection<String> accessLevels, int topK) {
        if (!StringUtils.hasText(q)) return List.of();

        List<RankEntry> bm25Rank = bm25Search(q, category, accessLevels, ES_SEARCH_SIZE);
        List<RankEntry> knnRank = knnSearch(q, category, accessLevels, ES_SEARCH_SIZE);

        log.debug("[ES] BM25 命中 {} 条, KNN 命中 {} 条", bm25Rank.size(), knnRank.size());

        return rrfFusion(bm25Rank, knnRank, topK);
    }

    /**
     * Phase 5 兼容: 纯 BM25 (供 RetrieverService 读取 chunk 信息).
     * Phase 6 中此方法不再被 hybridSearch 路径调用，
     * 但保留以支持仅需内容不需打分的场景.
     */
    public List<KbChunkDoc> search(String q, String category,
                                   Collection<String> accessLevels, int topK) {
        if (!StringUtils.hasText(q)) return List.of();
        List<RankEntry> entries = bm25Search(q, category, accessLevels, topK);
        return entries.stream().map(RankEntry::doc).collect(Collectors.toList());
    }

    // ──────────────────────────────────────────────
    // BM25 通道
    // ──────────────────────────────────────────────

    private List<RankEntry> bm25Search(String q, String category,
                                        Collection<String> accessLevels, int size) {
        StringBuilder bool = new StringBuilder("{");
        // Phase 6: 多字段检索 (content + questionVariants)
        bool.append("\"must\":[{\"multi_match\":{\"query\":")
                .append(jsonString(q))
                .append(",\"fields\":[\"content^1\",\"questionVariants^2\"]}}]");

        appendFilters(bool, category, accessLevels);
        bool.append("}");
        String dsl = "{\"bool\":" + bool + "}";
        log.debug("[ES] BM25 DSL: {}", dsl);

        StringQuery query = new StringQuery(dsl, PageRequest.of(0, size));
        SearchHits<KbChunkDoc> hits = operations.search(query, KbChunkDoc.class,
                IndexCoordinates.of(indexName));

        List<RankEntry> rank = new ArrayList<>();
        for (SearchHit<KbChunkDoc> h : hits.getSearchHits()) {
            double normScore = normalizeScore(h.getScore(), hits.getMaxScore());
            rank.add(new RankEntry(h.getContent(), normScore, "bm25"));
        }
        return rank;
    }

    // ──────────────────────────────────────────────
    // KNN 向量通道
    // ──────────────────────────────────────────────

    private List<RankEntry> knnSearch(String q, String category,
                                       Collection<String> accessLevels, int size) {
        float[] queryVec = computeQueryVector(q);
        if (queryVec == null || isZeroVector(queryVec)) {
            log.debug("[ES] KNN 跳过: 向量生成失败");
            return List.of();
        }

        // 构建 filter 部分
        String filterStr = buildFilterDsl(category, accessLevels);

        // ES 8.x _knn API: 直接在 embeddingVector (keyword) 上用 painless cosineSimilarity 脚本
        // 注意: embeddingVector 以 JSON 字符串存储, 需要 painless 解析
        String scriptSource =
                "float[] vec = new float[params.queryVector.length]; " +
                "for (int i = 0; i < params.queryVector.length; i++) { vec[i] = Float.parseFloat(doc['embeddingVector'].value.substring(1, doc['embeddingVector'].value.length()-1).split(',')[i].trim()); } " +
                "double dot = 0.0, normQ = 0.0, normD = 0.0; " +
                "for (int i = 0; i < vec.length; i++) { dot += vec[i] * params.queryVector[i]; normQ += params.queryVector[i] * params.queryVector[i]; normD += vec[i] * vec[i]; } " +
                "return normQ > 0 && normD > 0 ? dot / (Math.sqrt(normQ) * Math.sqrt(normD)) : 0.0;";

        String filterPart = filterStr.isEmpty() ? "" : ",\"filter\":" + filterStr;
        String dsl = String.format(
                "{\"query\":{\"script_score\":{\"query\":{\"match_all\":{}},\"script\":{\"source\":\"%s\",\"params\":{\"queryVector\":%s}}%s}}}",
                scriptSource.replace("\"", "\\\""), floatArrayToJson(queryVec), filterPart);

        log.debug("[ES] KNN DSL (script_score): {}", dsl.substring(0, Math.min(200, dsl.length())));

        try {
            StringQuery query = new StringQuery(dsl, PageRequest.of(0, size));
            SearchHits<KbChunkDoc> hits = operations.search(query, KbChunkDoc.class,
                    IndexCoordinates.of(indexName));

            List<RankEntry> rank = new ArrayList<>();
            for (SearchHit<KbChunkDoc> h : hits.getSearchHits()) {
                double normScore = normalizeScore(h.getScore(), hits.getMaxScore());
                rank.add(new RankEntry(h.getContent(), normScore, "knn"));
            }
            return rank;
        } catch (Exception e) {
            log.warn("[ES] KNN 检索失败: {}", e.getMessage());
            return List.of();
        }
    }

    /** 通过 /api/embeddings 查询向量 (使用 RestClient 透传到 Ollama). */
    private float[] computeQueryVector(String q) {
        return OllamaEmbeddingHttpClient.embed(q, props);
    }

    // ──────────────────────────────────────────────
    // RRF 融合
    // ──────────────────────────────────────────────

    /**
     * RRF(k=60) 融合两个排序列表.
     * score = Σ 1/(k+rank) ; rank 从 1 开始
     */
    List<HybridSearchResult> rrfFusion(List<RankEntry> bm25Rank,
                                        List<RankEntry> knnRank, int topK) {
        // 按 doc.id 去重，保留首次出现的 entry (BM25 优先同分时)
        Map<Long, RankEntry> seen = new LinkedHashMap<>();
        for (RankEntry e : bm25Rank) {
            seen.putIfAbsent(e.doc().getId(), e);
        }
        for (RankEntry e : knnRank) {
            seen.putIfAbsent(e.doc().getId(), e);
        }

        Map<Long, Double> rrfScore = new HashMap<>();
        for (RankEntry e : seen.values()) rrfScore.put(e.doc().getId(), 0.0);

        // BM25 RRF
        for (int i = 0; i < bm25Rank.size(); i++) {
            long id = bm25Rank.get(i).doc().getId();
            rrfScore.merge(id, 1.0 / (RRF_K + i + 1), Double::sum);
        }
        // KNN RRF
        for (int i = 0; i < knnRank.size(); i++) {
            long id = knnRank.get(i).doc().getId();
            rrfScore.merge(id, 1.0 / (RRF_K + i + 1), Double::sum);
        }

        // 重新从 seen 获取完整 doc 并按 RRF 分数排序
        return seen.values().stream()
                .map(e -> new HybridSearchResult(
                        e.doc(),
                        rrfScore.get(e.doc().getId()),
                        e.source()))
                .sorted(Comparator.comparingDouble(HybridSearchResult::rrfScore).reversed())
                .limit(topK)
                .collect(Collectors.toList());
    }

    // ──────────────────────────────────────────────
    // 辅助方法
    // ──────────────────────────────────────────────

    private void appendFilters(StringBuilder bool, String category, Collection<String> accessLevels) {
        if (StringUtils.hasText(category)) {
            bool.append(",\"filter\":[{\"term\":{\"category\":")
                    .append(jsonString(category)).append("}}]");
        }
        if (accessLevels != null && !accessLevels.isEmpty()) {
            StringBuilder values = new StringBuilder("[");
            boolean first = true;
            for (String s : accessLevels) {
                if (!first) values.append(",");
                values.append(jsonString(s));
                first = false;
            }
            values.append("]");
            if (bool.toString().contains("\"filter\":")) {
                int idx = bool.indexOf("\"filter\":");
                int end = bool.indexOf("]", idx);
                bool.insert(end, ",{\"terms\":{\"accessLevel\":" + values + "}}");
            } else {
                bool.append(",\"filter\":[{\"terms\":{\"accessLevel\":").append(values).append("}}]");
            }
        }
    }

    private String buildFilterDsl(String category, Collection<String> accessLevels) {
        if (!StringUtils.hasText(category) && (accessLevels == null || accessLevels.isEmpty())) {
            return "";
        }
        StringBuilder filters = new StringBuilder("[");
        boolean first = true;
        if (StringUtils.hasText(category)) {
            filters.append("{\"term\":{\"category\":").append(jsonString(category)).append("}}");
            first = false;
        }
        if (accessLevels != null && !accessLevels.isEmpty()) {
            if (!first) filters.append(",");
            StringBuilder values = new StringBuilder("[");
            boolean firstVal = true;
            for (String s : accessLevels) {
                if (!firstVal) values.append(",");
                values.append(jsonString(s));
                firstVal = false;
            }
            values.append("]");
            filters.append("{\"terms\":{\"accessLevel\":").append(values).append("}}");
        }
        filters.append("]");
        return filters.toString();
    }

    /** 分数归一化到 [0,1] (以 maxScore 为基准). */
    private static double normalizeScore(Float raw, Float maxScore) {
        if (raw == null) return 0.0;
        if (maxScore != null && maxScore > 0) {
            return Math.min(1.0, raw / maxScore);
        }
        return Math.max(0.0, Math.min(1.0, raw));
    }

    private static boolean isZeroVector(float[] v) {
        if (v == null) return true;
        for (float f : v) if (f != 0f) return false;
        return true;
    }

    private static String floatArrayToJson(float[] arr) {
        if (arr == null || arr.length == 0) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(arr[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    private static String jsonString(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append("\"").toString();
    }

    public long count() {
        try {
            return operations.count(
                    org.springframework.data.elasticsearch.core.query.Query.findAll(),
                    IndexCoordinates.of(indexName));
        } catch (Exception e) {
            log.warn("[ES] count 失败: {}", e.getMessage());
            return -1;
        }
    }

    public Map<String, Object> stats() {
        long n = count();
        return Map.of("docCount", n, "indexName", indexName, "available", available);
    }

    // ──────────────────────────────────────────────
    // 内部类型
    // ──────────────────────────────────────────────

    record RankEntry(KbChunkDoc doc, double normScore, String source) {}

    public record HybridSearchResult(KbChunkDoc doc, double rrfScore, String source) {}
}
