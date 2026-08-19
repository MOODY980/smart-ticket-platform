package com.platform.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.platform.ticket.entity.KbChunk;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface KbChunkMapper extends BaseMapper<KbChunk> {

    /**
     * FULLTEXT 全文检索, 命中由 MySQL 计算得分, 返回 Map 包含原始 score。
     * category 传空字符串或 null 表示不限类别。
     */
    @Select("""
        SELECT kc.id, kc.document_id AS documentId, kc.version,
               kc.chunk_no AS chunkNo, kc.content,
               MATCH(kc.content) AGAINST(#{kw} IN BOOLEAN MODE) AS score
          FROM kb_chunk kc
          JOIN kb_document kd ON kd.id = kc.document_id
                              AND kd.current_version = kc.version
                              AND kd.status = 1 AND kd.deleted = 0
         WHERE MATCH(kc.content) AGAINST(#{kw} IN BOOLEAN MODE)
           AND ( #{category} IS NULL OR #{category} = '' OR kd.category = #{category} )
         ORDER BY score DESC, kc.id ASC
         LIMIT #{topK}
    """)
    List<Map<String, Object>> fulltextSearch(@Param("kw") String keyword,
                                             @Param("category") String category,
                                             @Param("topK") int topK);

    /**
     * 全表扫描后在 Java 端做命中数评分。MySQL 不支持 FULLTEXT 时
     * 或者关键词小于 ngram token size 时使用。
     * 这里直接在 SELECT 列出所有字段, 不计算 score (Java 端算)。
     */
    @Select("""
        SELECT kc.id, kc.document_id AS documentId, kc.version,
               kc.chunk_no AS chunkNo, kc.content
          FROM kb_chunk kc
          JOIN kb_document kd ON kd.id = kc.document_id
                              AND kd.current_version = kc.version
                              AND kd.status = 1 AND kd.deleted = 0
         WHERE ( #{category} IS NULL OR #{category} = '' OR kd.category = #{category} )
         ORDER BY kc.id ASC
    """)
    List<KbChunk> scanAll(@Param("category") String category);

    /**
     * Phase 5: 用于 ES 全量重建. 联合 kb_document 拿到 category / accessLevel,
     * 这样 ES 文档可以直接承担权限/类目过滤 (避免二次 JOIN).
     */
    @Select("""
        SELECT kc.id, kc.document_id AS documentId, kc.version,
               kc.chunk_no AS chunkNo, kc.content, kc.question_variants AS questionVariants,
               kd.category AS category, kd.access_level AS accessLevel
          FROM kb_chunk kc
          JOIN kb_document kd ON kd.id = kc.document_id
                              AND kd.current_version = kc.version
                              AND kd.status = 1 AND kd.deleted = 0
         ORDER BY kc.id ASC
    """)
    List<Map<String, Object>> selectAllForIndex();
}