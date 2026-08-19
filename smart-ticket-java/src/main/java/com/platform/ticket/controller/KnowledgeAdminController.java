package com.platform.ticket.controller;

import com.platform.ticket.common.Result;
import com.platform.ticket.knowledge.embedding.OllamaEmbeddingService;
import com.platform.ticket.knowledge.search.KbChunkDoc;
import com.platform.ticket.knowledge.search.KbSearchService;
import com.platform.ticket.mapper.KbChunkMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Phase 5 + Phase 6: 知识库管理接口 (ADMIN).
 *
 * Phase 5:
 *  - POST /api/admin/knowledge/reindex  : 把 kb_chunk 全量重建到 ES (不含向量)
 *  - GET  /api/admin/knowledge/stats   : ES 索引统计 + MySQL 行数
 *
 * Phase 6:
 *  - POST /api/admin/knowledge/reindex  : 全量重建到 ES + 调用 Ollama 生成向量
 *  - GET  /api/admin/knowledge/stats    : 增加 embedding 向量字段统计
 */
@Slf4j
@Tag(name = "知识库管理 (ADMIN)")
@RestController
@RequestMapping("/admin/knowledge")
@RequiredArgsConstructor
public class KnowledgeAdminController {

    private final KbSearchService searchService;
    private final KbChunkMapper chunkMapper;
    private final OllamaEmbeddingService embeddingService;

    @Operation(summary = "Phase 6: 重建 ES 索引 (kb_chunk 全量 + 向量生成)")
    @PostMapping("/reindex")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Map<String, Object>> reindex() {
        if (!searchService.isAvailable()) {
            return Result.error(503, "ES 不可用 (knowledge.search.enabled=false 或索引初始化失败)");
        }
        long t0 = System.currentTimeMillis();

        List<Map<String, Object>> rows = chunkMapper.selectAllForIndex();
        int total = 0;
        int vectorSuccess = 0;
        int vectorFailed = 0;
        List<KbChunkDoc> docs = new ArrayList<>(rows.size());

        for (Map<String, Object> r : rows) {
            try {
                String content = asString(r.get("content"));
                float[] embedding = embeddingService.embed(content);
                if (!isZeroVector(embedding)) vectorSuccess++;
                else vectorFailed++;

                docs.add(KbChunkDoc.builder()
                        .id(asLong(r.get("id")))
                        .documentId(asLong(r.get("documentId")))
                        .version(asInt(r.get("version")))
                        .chunkNo(asInt(r.get("chunkNo")))
                        .content(content)
                        .questionVariants(asString(r.get("questionVariants")))
                        .embeddingVector(floatArrayToJson(embedding))
                        .category(asString(r.get("category")))
                        .accessLevel(asString(r.get("accessLevel")))
                        .build());
                total++;
            } catch (Exception e) {
                log.warn("[REINDEX] chunk id={} 生成向量失败: {}", r.get("id"), e.getMessage());
                vectorFailed++;
            }
        }

        int indexed = searchService.rebuildAll(docs);
        long cost = System.currentTimeMillis() - t0;
        log.info("[ES_ADMIN] reindex 完成: {} 条已索引, 向量成功={}, 失败={} ({} ms)",
                indexed, vectorSuccess, vectorFailed, cost);

        return Result.success(Map.of(
                "indexed", indexed,
                "total", total,
                "vectorSuccess", vectorSuccess,
                "vectorFailed", vectorFailed,
                "elapsedMs", cost,
                "indexName", searchService.getIndexName(),
                "available", searchService.isAvailable()
        ));
    }

    @Operation(summary = "检索状态: ES 文档数 + MySQL 行数 + 向量统计")
    @GetMapping("/stats")
    @PreAuthorize("hasAnyRole('ADMIN','AGENT')")
    public Result<Map<String, Object>> stats() {
        Map<String, Object> es = searchService.stats();
        long mysqlCount = chunkMapper.selectCount(null);
        return Result.success(Map.of(
                "es", es,
                "mysqlKbChunk", mysqlCount,
                "consistent", es.get("docCount") instanceof Number n
                        && n.longValue() == mysqlCount,
                "embeddingServiceHealthy", embeddingService.isHealthy(),
                "embeddingDimension", embeddingService.dimension()
        ));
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
}
