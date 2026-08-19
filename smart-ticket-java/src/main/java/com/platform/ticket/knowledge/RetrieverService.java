package com.platform.ticket.knowledge;

import com.platform.ticket.entity.KbChunk;
import com.platform.ticket.entity.KbDocument;
import com.platform.ticket.knowledge.search.KbChunkDoc;
import com.platform.ticket.knowledge.search.KbSearchService;
import com.platform.ticket.knowledge.search.KbSearchService.HybridSearchResult;
import com.platform.ticket.mapper.KbChunkMapper;
import com.platform.ticket.mapper.KbDocumentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Phase 5 + Phase 6: 检索服务.
 *
 * Phase 5: ES BM25 优先，ES 不可用时回退 MySQL FULLTEXT
 * Phase 6: ES 混合检索 (BM25 + KNN + RRF)，保留真实 RRF 分数，
 *           ES 完全不可用时才降级到 MySQL FULLTEXT (不再互斥二选一)
 *
 * 返回 ChunkHit 列表，score 字段为真实 RRF 归一化分数 (Phase 6 修复).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RetrieverService {

    private final KbChunkMapper chunkMapper;
    private final KbDocumentMapper documentMapper;

    @Autowired(required = false)
    private KbSearchService searchService;

    /** 测试桩用 setter, 避免 @Autowired(required=false) 字段在单测中注入失败. */
    public void setSearchService(KbSearchService searchService) {
        this.searchService = searchService;
    }

    public List<ChunkHit> retrieve(String question, String category, int topK) {
        List<String> tokens = tokenize(question);
        if (tokens.isEmpty()) {
            return List.of();
        }

        // Phase 6: 混合检索优先 (ES 任意可用时)
        if (searchService != null && searchService.isAvailable()) {
            try {
                List<HybridSearchResult> hybrid = searchService.hybridSearch(
                        question, category, null, topK);
                if (!hybrid.isEmpty()) {
                    log.debug("[HYBRID] 命中 {} 条 (category={})", hybrid.size(), category);
                    return toChunkHits(hybrid, topK);
                }
                log.debug("[HYBRID] 0 命中, fallback FULLTEXT");
            } catch (Exception e) {
                log.warn("[HYBRID] 检索异常, fallback FULLTEXT: {}", e.getMessage());
            }
        }

        // ES 完全不可用时，MySQL FULLTEXT 作为兜底
        return retrieveFromMySql(tokens, category, topK);
    }

    public List<KbDocument> loadDocuments(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return documentMapper.selectActiveByIds(new ArrayList<>(ids));
    }

    /** Phase 6: 将 HybridSearchResult 转换为 ChunkHit (RRF 真实分数). */
    private List<ChunkHit> toChunkHits(List<HybridSearchResult> hybrid, int topK) {
        // RRF 分数归一化到 [0,1]: 找最大值做基准
        double maxRrf = hybrid.stream()
                .mapToDouble(HybridSearchResult::rrfScore)
                .max().orElse(1.0);

        return hybrid.stream().limit(topK).map(h -> {
            KbChunk c = new KbChunk();
            c.setId(h.doc().getId());
            c.setDocumentId(h.doc().getDocumentId());
            c.setVersion(h.doc().getVersion());
            c.setChunkNo(h.doc().getChunkNo());
            c.setContent(h.doc().getContent());

            ChunkHit hit = new ChunkHit();
            hit.setChunk(c);
            // Phase 6: 使用真实 RRF 归一化分数，不再丢弃
            hit.setScore(maxRrf > 0 ? h.rrfScore() / maxRrf : 0.0);
            return hit;
        }).collect(Collectors.toList());
    }

    /** Phase 3 原始: MySQL FULLTEXT + LIKE fallback (ES 不可用时的兜底). */
    private List<ChunkHit> retrieveFromMySql(List<String> tokens, String category, int topK) {
        List<ChunkHit> candidates = new ArrayList<>();
        try {
            String fulltextKw = plusAllKeywords(tokens);
            List<Map<String, Object>> ft = chunkMapper.fulltextSearch(
                    fulltextKw, category, Math.max(topK * 2, 8));
            if (ft != null && !ft.isEmpty()) {
                for (Map<String, Object> row : ft) {
                    ChunkHit hit = mapRow(row);
                    if (hit != null) candidates.add(hit);
                }
            }
        } catch (Exception e) {
            log.warn("FULLTEXT 检索失败, 降级 LIKE: {}", e.getMessage());
        }

        if (candidates.isEmpty()) {
            List<KbChunk> scan = chunkMapper.scanAll(category);
            for (KbChunk c : scan) {
                int hits = 0;
                String body = c.getContent() == null ? "" : c.getContent();
                for (String t : tokens) {
                    if (body.contains(t)) hits++;
                }
                if (hits == 0) continue;
                ChunkHit hit = new ChunkHit();
                hit.setChunk(c);
                hit.setScore((double) hits / Math.max(1, tokens.size()));
                candidates.add(hit);
            }
        }

        return candidates.stream()
                .sorted(Comparator.comparingDouble(ChunkHit::getScore).reversed())
                .limit(topK)
                .collect(Collectors.toList());
    }

    private ChunkHit mapRow(Map<String, Object> row) {
        try {
            KbChunk c = new KbChunk();
            c.setId(asLong(row.get("id")));
            c.setDocumentId(asLong(row.get("documentId")));
            c.setVersion(asInt(row.get("version")));
            c.setChunkNo(asInt(row.get("chunkNo")));
            c.setContent(asString(row.get("content")));

            Object s = row.get("score");
            double score = 0.0;
            if (s instanceof BigDecimal bd) score = bd.doubleValue();
            else if (s instanceof Number n) score = n.doubleValue();

            ChunkHit hit = new ChunkHit();
            hit.setChunk(c);
            hit.setScore(score);
            return hit;
        } catch (Exception e) {
            log.warn("解析检索结果失败: {}", e.getMessage());
            return null;
        }
    }

    private static Long asLong(Object o) {
        if (o == null) return null;
        if (o instanceof BigDecimal bd) return bd.longValue();
        if (o instanceof Number n) return n.longValue();
        return Long.parseLong(o.toString());
    }

    private static Integer asInt(Object o) {
        if (o == null) return null;
        if (o instanceof BigDecimal bd) return bd.intValue();
        if (o instanceof Number n) return n.intValue();
        return Integer.parseInt(o.toString());
    }

    private static String asString(Object o) {
        return o == null ? null : o.toString();
    }

    private String plusAllKeywords(List<String> tokens) {
        return tokens.stream()
                .map(t -> "+" + t.replace("+", "").replace("-", ""))
                .collect(Collectors.joining(" "));
    }

    /** 简单中文分词: 2~4 字 ngram + 英文/数字单词. */
    private List<String> tokenize(String text) {
        if (!StringUtils.hasText(text)) return List.of();
        text = text.replaceAll("[\\p{Punct}\\s]+", " ").trim();
        List<String> tokens = new ArrayList<>();
        for (String w : text.split("\\s+")) {
            if (w.matches("^[A-Za-z0-9]+$") && w.length() >= 2) {
                tokens.add(w);
            }
        }
        String cn = text.replaceAll("[^\\u4e00-\\u9fa5]", "");
        for (int n = 2; n <= 4; n++) {
            for (int i = 0; i + n <= cn.length(); i++) {
                String g = cn.substring(i, i + n);
                if (stopword(g)) continue;
                tokens.add(g);
            }
        }
        return tokens.stream().distinct().limit(20).collect(Collectors.toList());
    }

    private static final Set<String> STOP = Set.of(
            "怎么", "如何", "请问", "可以", "不能", "无法", "一下", "我们", "你们",
            "我的", "这个", "那个", "还是", "没有", "好的", "为什么",
            "什么", "哪些", "帮忙", "您好", "你好", "谢谢", "这里",
            "那里", "现在", "目前", "以前", "后来"
    );

    private boolean stopword(String s) {
        return STOP.contains(s);
    }
}
