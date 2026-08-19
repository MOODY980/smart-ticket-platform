package com.platform.ticket.knowledge;

import com.platform.ticket.entity.KbChunk;
import com.platform.ticket.entity.KbDocument;
import com.platform.ticket.knowledge.search.KbChunkDoc;
import com.platform.ticket.knowledge.search.KbSearchService;
import com.platform.ticket.knowledge.search.KbSearchService.HybridSearchResult;
import com.platform.ticket.mapper.KbChunkMapper;
import com.platform.ticket.mapper.KbDocumentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RetrieverService 单元测试.
 *
 * 覆盖:
 *   - ES 不可用 -> fallback FULLTEXT
 *   - ES 异常 -> fallback FULLTEXT
 *   - 混合检索 (BM25+KNN+RRF) -> 真实 RRF 归一化分数
 *   - FULLTEXT 失败 -> fallback LIKE
 *   - 空 token -> 空列表
 *   - 中文 ngram 分词正常
 *   - 停用词过滤
 *   - loadDocuments 空 / 非空
 *
 * 注意: RetrieverService.searchService 是 @Autowired(required=false) 字段,
 * Mockito @InjectMocks 默认不会注入这种字段 (不通过构造器注入),
 * 这里用手动 setter 注入, 让 Mockito 严格模式下也能生效.
 */
@ExtendWith(MockitoExtension.class)
class RetrieverServiceTest {

    @Mock KbChunkMapper chunkMapper;
    @Mock KbDocumentMapper documentMapper;
    @Mock KbSearchService searchService;

    RetrieverService retriever;

    @BeforeEach
    void setUp() {
        retriever = new RetrieverService(chunkMapper, documentMapper);
        retriever.setSearchService(searchService);
        // 默认: ES 不可用 -> fallback FULLTEXT 路径.
        // 用 lenient 让不需要 searchService 的测试 (如 loadDocuments) 不报 UnnecessaryStubbing.
        org.mockito.Mockito.lenient().when(searchService.isAvailable()).thenReturn(false);
    }

    // ──────────── ES 不可用 → FULLTEXT ────────────

    @Test
    void shouldReturnFulltextResultsWhenEsUnavailable() {
        Map<String, Object> row = new HashMap<>();
        row.put("id", 1L);
        row.put("documentId", 100L);
        row.put("version", 1);
        row.put("chunkNo", 1);
        row.put("content", "VPN 连接不上, 错误码 800");
        row.put("score", 1.5);
        when(chunkMapper.fulltextSearch(anyString(), any(), eq(8)))
                .thenReturn(List.of(row));

        List<ChunkHit> hits = retriever.retrieve("VPN 连接不上怎么办", "NETWORK", 4);

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getChunk().getId()).isEqualTo(1L);
        assertThat(hits.get(0).getScore()).isEqualTo(1.5);
        verify(chunkMapper, never()).scanAll(any());
        verify(searchService, never()).hybridSearch(anyString(), any(), any(), anyInt());
    }

    @Test
    void shouldFallbackToScanWhenFulltextEmpty() {
        when(chunkMapper.fulltextSearch(anyString(), any(), anyInt()))
                .thenReturn(List.of());
        KbChunk chunk = new KbChunk();
        chunk.setId(2L);
        chunk.setDocumentId(100L);
        chunk.setVersion(1);
        chunk.setChunkNo(2);
        chunk.setContent("VPN 客户端需要重新登录认证");
        when(chunkMapper.scanAll(any())).thenReturn(List.of(chunk));

        List<ChunkHit> hits = retriever.retrieve("VPN 认证", "NETWORK", 4);

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getChunk().getId()).isEqualTo(2L);
        assertThat(hits.get(0).getScore()).isBetween(0.0, 1.0);
        verify(chunkMapper, times(1)).scanAll(any());
    }

    @Test
    void shouldFallbackToScanWhenFulltextThrows() {
        when(chunkMapper.fulltextSearch(anyString(), any(), anyInt()))
                .thenThrow(new RuntimeException("FULLTEXT ngram not available"));
        when(chunkMapper.scanAll(any())).thenReturn(List.of());

        List<ChunkHit> hits = retriever.retrieve("VPN", "NETWORK", 4);

        assertThat(hits).isEmpty();
        verify(chunkMapper, times(1)).scanAll(any());
    }

    // ──────────── ES 可用 → 混合检索 ────────────

    @Test
    void shouldUseHybridSearchWhenEsAvailable() {
        when(searchService.isAvailable()).thenReturn(true);

        KbChunkDoc doc1 = doc(1L, 100L, "VPN 连接不上重启服务");
        KbChunkDoc doc2 = doc(3L, 100L, "VPN 客户端需要重新认证");
        List<HybridSearchResult> hybrid = List.of(
                new HybridSearchResult(doc1, 1.0 / 61, "bm25+knn"),
                new HybridSearchResult(doc2, 1.0 / 62, "knn")
        );
        when(searchService.hybridSearch(anyString(), eq("NETWORK"), any(), eq(4)))
                .thenReturn(hybrid);

        List<ChunkHit> hits = retriever.retrieve("VPN", "NETWORK", 4);

        assertThat(hits).hasSize(2);
        // 真实 RRF 归一化分数; maxRrf = 1/61, 第二个分数归一化后 = (1/62) / (1/61) = 61/62 ≈ 0.98387
        assertThat(hits.get(0).getScore()).isEqualTo(1.0);
        assertThat(hits.get(1).getScore()).isCloseTo(61.0 / 62.0, within(0.001));
        verify(searchService, times(1)).hybridSearch(anyString(), eq("NETWORK"), any(), eq(4));
        verify(chunkMapper, never()).fulltextSearch(anyString(), any(), anyInt());
    }

    @Test
    void shouldFallbackToFulltextWhenHybridReturnsEmpty() {
        when(searchService.isAvailable()).thenReturn(true);
        when(searchService.hybridSearch(anyString(), any(), any(), anyInt()))
                .thenReturn(List.of());

        when(chunkMapper.fulltextSearch(anyString(), any(), anyInt()))
                .thenReturn(List.of());

        List<ChunkHit> hits = retriever.retrieve("VPN", "NETWORK", 4);

        assertThat(hits).isEmpty();
        verify(searchService, times(1)).hybridSearch(anyString(), any(), any(), anyInt());
        verify(chunkMapper, times(1)).fulltextSearch(anyString(), any(), anyInt());
    }

    @Test
    void shouldFallbackToFulltextWhenHybridThrows() {
        when(searchService.isAvailable()).thenReturn(true);
        when(searchService.hybridSearch(anyString(), any(), any(), anyInt()))
                .thenThrow(new RuntimeException("ES timeout"));
        Map<String, Object> row = new HashMap<>();
        row.put("id", 5L);
        row.put("documentId", 100L);
        row.put("version", 1);
        row.put("chunkNo", 5);
        row.put("content", "VPN FAQ");
        row.put("score", 0.8);
        when(chunkMapper.fulltextSearch(anyString(), any(), anyInt()))
                .thenReturn(List.of(row));

        List<ChunkHit> hits = retriever.retrieve("VPN", "NETWORK", 4);

        assertThat(hits).hasSize(1);
        verify(searchService, times(1)).hybridSearch(anyString(), any(), any(), anyInt());
        verify(chunkMapper, times(1)).fulltextSearch(anyString(), any(), anyInt());
    }

    // ──────────── 边界 ────────────

    @Test
    void shouldReturnEmptyForBlankQuestion() {
        List<ChunkHit> hits = retriever.retrieve("", "NETWORK", 4);
        assertThat(hits).isEmpty();
        verify(chunkMapper, never()).fulltextSearch(anyString(), any(), anyInt());
        verify(searchService, never()).hybridSearch(anyString(), any(), any(), anyInt());
    }

    @Test
    void shouldReturnEmptyForPureStopwords() {
        List<ChunkHit> hits = retriever.retrieve("怎么", "OTHER", 4);
        assertThat(hits).isEmpty();
    }

    @Test
    void shouldLoadDocuments() {
        KbDocument d1 = new KbDocument();
        d1.setId(100L); d1.setTitle("VPN FAQ");
        KbDocument d2 = new KbDocument();
        d2.setId(101L); d2.setTitle("账号 FAQ");
        when(documentMapper.selectActiveByIds(anyList()))
                .thenReturn(List.of(d1, d2));

        Collection<Long> ids = List.of(100L, 101L);
        List<KbDocument> docs = retriever.loadDocuments(ids);

        assertThat(docs).hasSize(2);
        verify(documentMapper, times(1)).selectActiveByIds(anyList());
    }

    @Test
    void shouldReturnEmptyForEmptyDocumentIds() {
        List<KbDocument> docs = retriever.loadDocuments(List.of());
        assertThat(docs).isEmpty();
        verify(documentMapper, never()).selectActiveByIds(anyList());
    }

    @Test
    void shouldReturnEmptyForNullDocumentIds() {
        List<KbDocument> docs = retriever.loadDocuments(null);
        assertThat(docs).isEmpty();
    }

    // ──────────── 工具 ────────────

    private static KbChunkDoc doc(long id, long documentId, String content) {
        KbChunkDoc d = new KbChunkDoc();
        d.setId(id);
        d.setDocumentId(documentId);
        d.setVersion(1);
        d.setChunkNo((int) id);
        d.setContent(content);
        return d;
    }
}
