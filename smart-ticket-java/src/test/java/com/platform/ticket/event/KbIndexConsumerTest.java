package com.platform.ticket.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.ticket.event.dto.KbIndexedPayload;
import com.platform.ticket.knowledge.embedding.OllamaEmbeddingService;
import com.platform.ticket.knowledge.search.KbChunkDoc;
import com.platform.ticket.knowledge.search.KbSearchService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KbIndexConsumerTest {

    @Mock KbSearchService searchService;
    @Mock OllamaEmbeddingService embeddingService;
    @Mock Channel channel;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
    private KbIndexConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new KbIndexConsumer(searchService, embeddingService, objectMapper);
    }

    @Test
    void shouldIndexOnIndexAction() throws IOException {
        when(searchService.isAvailable()).thenReturn(true);
        when(embeddingService.embed(anyString())).thenReturn(new float[]{0.1f, 0.2f, 0.3f});
        KbIndexedPayload p = KbIndexedPayload.builder()
                .eventType("KbIndexed")
                .aggregateType("knowledge")
                .aggregateId("42")
                .action(KbIndexedPayload.ACTION_INDEX)
                .chunkId(42L)
                .documentId(7L)
                .version(1)
                .chunkNo(2)
                .content("VPN 客户端登录失败时")
                .questionVariants("VPN打不开")
                .category("NETWORK")
                .accessLevel("PUBLIC")
                .build();
        byte[] body = objectMapper.writeValueAsBytes(p);

        consumer.onKbIndexed(body, 100L, channel);

        ArgumentCaptor<KbChunkDoc> cap = ArgumentCaptor.forClass(KbChunkDoc.class);
        verify(searchService, times(1)).index(cap.capture());
        KbChunkDoc indexed = cap.getValue();
        assertThat(indexed.getId()).isEqualTo(42L);
        assertThat(indexed.getDocumentId()).isEqualTo(7L);
        assertThat(indexed.getContent()).contains("VPN");
        assertThat(indexed.getQuestionVariants()).isEqualTo("VPN打不开");
        verify(channel, times(1)).basicAck(eq(100L), eq(false));
        verify(searchService, never()).deleteByDocumentId(anyLong());
    }

    @Test
    void shouldDeleteOnDeleteAction() throws IOException {
        when(searchService.isAvailable()).thenReturn(true);
        when(searchService.deleteByDocumentId(anyLong())).thenReturn(3L);
        KbIndexedPayload p = KbIndexedPayload.builder()
                .eventType("KbIndexed")
                .aggregateType("knowledge")
                .aggregateId("doc-7")
                .action(KbIndexedPayload.ACTION_DELETE)
                .documentId(7L)
                .build();
        byte[] body = objectMapper.writeValueAsBytes(p);

        consumer.onKbIndexed(body, 200L, channel);

        verify(searchService, times(1)).deleteByDocumentId(eq(7L));
        verify(searchService, never()).index(any(KbChunkDoc.class));
        verify(channel, times(1)).basicAck(eq(200L), eq(false));
    }

    @Test
    void shouldNackWhenEsUnavailable() throws IOException {
        when(searchService.isAvailable()).thenReturn(false);
        KbIndexedPayload p = KbIndexedPayload.builder()
                .eventType("KbIndexed")
                .aggregateType("knowledge")
                .action(KbIndexedPayload.ACTION_INDEX)
                .chunkId(99L)
                .documentId(1L)
                .build();
        byte[] body = objectMapper.writeValueAsBytes(p);

        consumer.onKbIndexed(body, 300L, channel);

        verify(searchService, never()).index(any(KbChunkDoc.class));
        verify(channel, times(1)).basicNack(eq(300L), eq(false), eq(false));
        verify(channel, never()).basicAck(anyLong(), any(Boolean.class));
    }

    @Test
    void shouldNackOnException() throws IOException {
        when(searchService.isAvailable()).thenReturn(true);
        when(embeddingService.embed(anyString())).thenReturn(new float[]{0f});
        doThrow(new RuntimeException("ES down")).when(searchService).index(any(KbChunkDoc.class));
        KbIndexedPayload p = KbIndexedPayload.builder()
                .eventType("KbIndexed")
                .aggregateType("knowledge")
                .action(KbIndexedPayload.ACTION_INDEX)
                .chunkId(1L)
                .documentId(1L)
                .content("test")
                .build();
        byte[] body = objectMapper.writeValueAsBytes(p);

        consumer.onKbIndexed(body, 400L, channel);

        verify(channel, times(1)).basicNack(eq(400L), eq(false), eq(false));
    }
}
