package com.platform.ticket.knowledge.search;

import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;

/**
 * Phase 5: ES chunk repository.
 *
 * 自定义检索由 KbSearchService 用 ElasticsearchOperations 完成 (BM25 + term filter),
 * 这里只暴露 CRUD + count.
 */
public interface KbChunkRepository extends ElasticsearchRepository<KbChunkDoc, Long> {
    long deleteByDocumentId(Long documentId);
}