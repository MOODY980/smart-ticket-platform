package com.platform.ticket.knowledge.search;

import com.platform.ticket.knowledge.KnowledgeProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KbSearchServiceTest {

    @Mock ElasticsearchOperations operations;
    @Mock IndexOperations indexOps;

    private KnowledgeProperties props;

    @BeforeEach
    void setUp() {
        props = new KnowledgeProperties();
    }

    @Test
    void shouldNotInitIndexWhenDisabled() {
        props.getSearch().setEnabled(false);
        KbSearchService svc = new KbSearchService(operations, props);
        svc.init();
        assertThat(svc.isAvailable()).isFalse();
        verify(operations, never()).indexOps(any(IndexCoordinates.class));
    }

    @Test
    void shouldInitIndexWhenEnabled() {
        props.getSearch().setEnabled(true);
        when(operations.indexOps(any(IndexCoordinates.class))).thenReturn(indexOps);
        when(indexOps.exists()).thenReturn(false);

        KbSearchService svc = new KbSearchService(operations, props);
        svc.init();

        assertThat(svc.isAvailable()).isTrue();
        verify(indexOps, times(1)).create();
        verify(indexOps, times(1)).putMapping(eq(KbChunkDoc.class));
    }

    @Test
    void shouldSkipCreateWhenIndexExists() {
        props.getSearch().setEnabled(true);
        when(operations.indexOps(any(IndexCoordinates.class))).thenReturn(indexOps);
        when(indexOps.exists()).thenReturn(true);

        KbSearchService svc = new KbSearchService(operations, props);
        svc.init();

        assertThat(svc.isAvailable()).isTrue();
        verify(indexOps, never()).create();
    }

    @Test
    void shouldFallbackToFalseWhenInitFails() {
        props.getSearch().setEnabled(true);
        when(operations.indexOps(any(IndexCoordinates.class))).thenReturn(indexOps);
        when(indexOps.exists()).thenThrow(new RuntimeException("ES down"));

        KbSearchService svc = new KbSearchService(operations, props);
        svc.init();

        assertThat(svc.isAvailable()).isFalse();
    }

    @Test
    void shouldReturnConfiguredIndexName() {
        props.getSearch().setEnabled(false);
        props.getSearch().setIndexName("kb_chunk_v2");
        KbSearchService svc = new KbSearchService(operations, props);
        assertThat(svc.getIndexName()).isEqualTo("kb_chunk_v2");
    }

    @Test
    void shouldIndexAndBulkSkipEmpty() {
        props.getSearch().setEnabled(true);
        KbSearchService svc = new KbSearchService(operations, props);

        KbChunkDoc d = KbChunkDoc.builder().id(1L).documentId(2L).content("x").build();
        svc.index(d);
        verify(operations, times(1)).save(eq(d), any(IndexCoordinates.class));

        svc.bulkIndex(List.of());
        verify(operations, never()).save(any(List.class), any(IndexCoordinates.class));
    }
}