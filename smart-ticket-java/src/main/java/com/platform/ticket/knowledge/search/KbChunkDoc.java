package com.platform.ticket.knowledge.search;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;

/**
 * Phase 5 + Phase 6: Elasticsearch chunk 文档.
 *
 * Phase 5: content (BM25) + category/accessLevel (filter)
 * Phase 6: embeddingVector JSON (KNN via raw DSL) + questionVariants (多字段 BM25)
 *
 * - createIndex = false: mapping 由 KbSearchService 在启动时显式 PUT,
 *   避免 Spring Data 自动推断导致字段类型不一致.
 * - 向量以 JSON 字符串存储 (e.g. "[0.1, 0.2, ...]")，
 *   KNN 查询通过 raw ES DSL (不含 Spring Data 注解) 执行.
 *   向量维度由 OllamaEmbeddingService.dimension() 配置 (nomic-embed-text = 768).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(indexName = "kb_chunk", createIndex = false)
public class KbChunkDoc {

    @Id
    private Long id;

    @Field(type = FieldType.Long)
    private Long documentId;

    @Field(type = FieldType.Integer)
    private Integer version;

    @Field(type = FieldType.Integer)
    private Integer chunkNo;

    /** 主检索内容 (BM25 + 候选过滤). */
    @Field(type = FieldType.Text, analyzer = "standard")
    private String content;

    /**
     * Phase 6: 语义检索字段.
     * 存储原始问题的多个中文表述变体 (同义词/口语化问法),
     * 与 content 一起参加 multi_match 检索，提高召回率.
     * 示例: "VPN打不开", "VPN连接不上", "VPN怎么连"
     */
    @Field(type = FieldType.Text, analyzer = "standard")
    private String questionVariants;

    /**
     * Phase 6: 768 维向量 (nomic-embed-text), 存储为 JSON 字符串.
     *
     * 使用 keyword 类型避免 Spring Data 报错; KNN 检索通过
     * KbSearchService 中的 raw ES DSL knn query 直接访问此字段.
     */
    @Field(type = FieldType.Keyword, index = false)
    private String embeddingVector;

    /** 类目过滤 (keyword, 不参与检索). */
    @Field(type = FieldType.Keyword)
    private String category;

    /** 访问级别过滤 (keyword, 不参与检索). */
    @Field(type = FieldType.Keyword)
    private String accessLevel;
}
