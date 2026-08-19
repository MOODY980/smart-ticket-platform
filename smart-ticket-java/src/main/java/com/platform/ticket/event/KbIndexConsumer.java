package com.platform.ticket.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.ticket.event.dto.KbIndexedPayload;
import com.platform.ticket.knowledge.embedding.OllamaEmbeddingService;
import com.platform.ticket.knowledge.search.KbChunkDoc;
import com.platform.ticket.knowledge.search.KbSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import com.rabbitmq.client.Channel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Phase 5 + Phase 6: ES 索引消费者.
 *
 * Phase 5: INDEX → KbSearchService.index(KbChunkDoc)
 *           DELETE → KbSearchService.deleteByDocumentId(documentId)
 * Phase 6: 索引时同步调用 OllamaEmbeddingService 生成向量，写入 embeddingVector 字段.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KbIndexConsumer {

    private final KbSearchService searchService;
    private final OllamaEmbeddingService embeddingService;
    private final ObjectMapper objectMapper;

    @RabbitListener(queues = "${eventbus.knowledge-index-queue}",
            containerFactory = "rabbitListenerContainerFactory")
    public void onKbIndexed(@Payload byte[] body,
                            @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                            Channel channel) throws IOException {
        try {
            String json = new String(body, StandardCharsets.UTF_8);
            JsonNode tree = objectMapper.readTree(json);
            KbIndexedPayload ev = objectMapper.treeToValue(tree, KbIndexedPayload.class);

            if (!searchService.isAvailable()) {
                log.warn("[ES_C] 收到索引事件但 ES 不可用, 路由到死信: type={} aggregateId={}",
                        ev.getEventType(), ev.getAggregateId());
                channel.basicNack(tag, false, false);
                return;
            }

            if (KbIndexedPayload.ACTION_DELETE.equalsIgnoreCase(ev.getAction())) {
                long removed = searchService.deleteByDocumentId(ev.getDocumentId());
                log.info("[ES_C] 移除 documentId={} 的所有 chunk ({} 条)", ev.getDocumentId(), removed);
            } else {
                // Phase 6: 生成向量
                float[] embedding = embeddingService.embed(ev.getContent());

                KbChunkDoc doc = KbChunkDoc.builder()
                        .id(ev.getChunkId())
                        .documentId(ev.getDocumentId())
                        .version(ev.getVersion())
                        .chunkNo(ev.getChunkNo())
                        .content(ev.getContent())
                        .questionVariants(ev.getQuestionVariants())
                        .embeddingVector(floatArrayToJson(embedding))
                        .category(ev.getCategory())
                        .accessLevel(ev.getAccessLevel())
                        .build();
                searchService.index(doc);
                log.info("[ES_C] 索引 chunk: id={} docId={} v={} vectorNonZero={}",
                        ev.getChunkId(), ev.getDocumentId(), ev.getVersion(),
                        isNonZero(embedding));
            }
            channel.basicAck(tag, false);
        } catch (Exception e) {
            log.error("[ES_C] 处理 kb 索引事件失败: {}", e.getMessage(), e);
            channel.basicNack(tag, false, false);
        }
    }

    private static boolean isNonZero(float[] v) {
        if (v == null) return false;
        for (float f : v) if (f != 0f) return true;
        return false;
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
