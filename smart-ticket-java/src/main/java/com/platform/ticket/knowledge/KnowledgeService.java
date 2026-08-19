package com.platform.ticket.knowledge;

import com.platform.ticket.entity.KbDocument;
import com.platform.ticket.entity.KbReference;
import com.platform.ticket.event.OutboxWriter;
import com.platform.ticket.event.dto.KnowledgeEventPayload;
import com.platform.ticket.knowledge.dto.AskResponse;
import com.platform.ticket.knowledge.dto.CitationDto;
import com.platform.ticket.mapper.KbReferenceMapper;
import com.platform.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeService {

    private final RetrieverService retriever;
    private final CitationValidator validator;
    private final LlmProvider llm;
    private final KnowledgeProperties props;
    private final KbReferenceMapper referenceMapper;
    private final OutboxWriter outboxWriter;

    @Transactional
    public AskResponse ask(String question, String category, Integer topK, String userRole, LoginUser actor) {
        long t0 = System.currentTimeMillis();
        int k = topK == null ? props.getRetrieval().getTopK() : Math.max(1, Math.min(topK, 8));

        String askId = UUID.randomUUID().toString();

        // 1) 检索
        List<ChunkHit> hits = retriever.retrieve(question, category, k);
        log.info("RAG 检索: question='{}' category={} -> {} 命中",
                question, category, hits.size());

        // 2) 加载文档元数据 (用于 prompt)
        List<Long> docIds = hits.stream()
                .map(h -> h.getChunk().getDocumentId())
                .distinct()
                .toList();
        List<KbDocument> docs = retriever.loadDocuments(docIds);
        // 与 hits 一一对应
        List<KbDocument> aligned = new ArrayList<>();
        for (ChunkHit hit : hits) {
            KbDocument matched = docs.stream()
                    .filter(d -> d.getId().equals(hit.getChunk().getDocumentId()))
                    .findFirst().orElse(null);
            aligned.add(matched);
        }

        // 3) access_level 过滤 (PUBLIC 全员, INTERNAL 普通用户可见, ADMIN 仅管理员)
        List<ChunkHit> filteredHits = new ArrayList<>();
        List<KbDocument> filteredDocs = new ArrayList<>();
        String effectiveCategory = category;
        for (int i = 0; i < hits.size(); i++) {
            KbDocument d = aligned.get(i);
            if (d == null) continue;
            if (!accessible(d.getAccessLevel(), userRole)) {
                log.debug("跳过越权文档: id={} accessLevel={} userRole={}",
                        d.getId(), d.getAccessLevel(), userRole);
                continue;
            }
            filteredHits.add(hits.get(i));
            filteredDocs.add(d);
            if (effectiveCategory == null && d.getCategory() != null) {
                effectiveCategory = d.getCategory();
            }
        }

        // 4) 无可用候选, 立即返回
        AskResponse resp = new AskResponse();
        resp.setAskId(askId);
        resp.setModel(llm.modelName());

        if (filteredHits.isEmpty()) {
            resp.setAnswer("知识库中暂无相关文档, 建议提交工单。");
            resp.setCitations(List.of());
            resp.setKnowledgeMissing(true);
            resp.setLatencyMs(System.currentTimeMillis() - t0);

            recordKnowledgeEvent(askId, question, effectiveCategory, 0, true,
                    resp.getLatencyMs(), 0L, llm.modelName(), actor);
            return resp;
        }

        // 5) 拼 prompt 调 LLM
        String userPrompt = PromptTemplate.buildUserPrompt(question, filteredHits, filteredDocs);
        long llmT0 = System.currentTimeMillis();
        String llmAnswer = llm.chat(PromptTemplate.DEFAULT_SYSTEM, userPrompt);
        long llmLatency = System.currentTimeMillis() - llmT0;

        // 6) 引用解析与校验
        List<Integer> ranks = validator.extract(llmAnswer, filteredHits.size());
        String cleanAnswer = validator.stripMarkers(llmAnswer);

        boolean missing = cleanAnswer.contains("知识库中暂无相关文档");

        // 7) 写引用日志
        List<CitationDto> cites = new ArrayList<>();
        if (!missing && ranks.isEmpty() && !cleanAnswer.isEmpty()) {
            // LLM 没有引用任何 chunk, 视为不安全回答, 标记为 missing
            log.warn("LLM 未输出 [doc:N] 引用, 降级为 missing");
            missing = true;
            cleanAnswer = "知识库中暂无相关文档, 建议提交工单。";
        } else {
            for (Integer rank : ranks) {
                int idx = rank - 1;
                ChunkHit hit = filteredHits.get(idx);
                KbDocument d = filteredDocs.get(idx);
                CitationDto c = new CitationDto();
                c.setDocumentId(d.getId());
                c.setDocumentTitle(d.getTitle());
                c.setDocumentCategory(d.getCategory());
                c.setVersion(d.getCurrentVersion());
                c.setChunkId(hit.getChunk().getId());
                c.setChunkNo(hit.getChunk().getChunkNo());
                c.setSnippet(snippet(hit.getChunk().getContent()));
                c.setRelevanceScore(BigDecimal.valueOf(hit.getScore())
                        .setScale(4, RoundingMode.HALF_UP));
                c.setRankPos(rank);
                cites.add(c);

                KbReference ref = new KbReference();
                ref.setAskId(askId);
                ref.setChunkId(hit.getChunk().getId());
                ref.setDocumentId(d.getId());
                ref.setVersion(d.getCurrentVersion());
                ref.setRankPos(rank);
                ref.setRelevanceScore(c.getRelevanceScore());
                ref.setCreatedAt(LocalDateTime.now());
                try {
                    referenceMapper.insert(ref);
                } catch (Exception ex) {
                    log.warn("写入 kb_reference 失败: {}", ex.getMessage());
                }
            }
        }

        resp.setAnswer(cleanAnswer);
        resp.setCitations(cites);
        resp.setKnowledgeMissing(missing);
        resp.setLlmLatencyMs(llmLatency);
        resp.setLatencyMs(System.currentTimeMillis() - t0);

        log.info("RAG 问答完成: askId={} 引用={} 耗时={}ms (LLM {}ms)",
                askId, cites.size(), resp.getLatencyMs(), llmLatency);

        recordKnowledgeEvent(askId, question, effectiveCategory, cites.size(), missing,
                resp.getLatencyMs(), llmLatency, llm.modelName(), actor);

        return resp;
    }

    /**
     * 同事务写入 outbox (kb_reference 已经在 for 循环中 insert 完成),
     * 这里不强制 @Transactional (KnowledgeService 整体方法无事务),
     * OutboxWriter 在没有事务时仍可以运行 (但是会报 TransactionRequiredException).
     *
     * 因此 KnowledgeService.ask 加上 @Transactional, 保证 kb_reference 与 outbox 同写.
     * 注意: 该注解在本方法上加 (默认 REQUIRED), 通过 Spring proxy 生效.
     */
    private void recordKnowledgeEvent(String askId, String question, String category,
                                      int citationCount, boolean knowledgeMissing,
                                      long latencyMs, long llmLatencyMs, String model,
                                      LoginUser actor) {
        try {
            KnowledgeEventPayload p = KnowledgeEventPayload.builder()
                    .eventType("RagAsked")
                    .aggregateType("knowledge")
                    .aggregateId(askId)
                    .occurredAt(LocalDateTime.now())
                    .actorId(actor == null ? null : actor.getUserId())
                    .actorRole(actor == null ? "ANONYMOUS" : actor.getRole())
                    .askId(askId)
                    .questionSnippet(snippet(question))
                    .category(category)
                    .citationCount(citationCount)
                    .knowledgeMissing(knowledgeMissing)
                    .latencyMs(latencyMs)
                    .llmLatencyMs(llmLatencyMs)
                    .model(model)
                    .build();
            outboxWriter.record(p, "knowledge.asked");
        } catch (Exception ex) {
            log.warn("写入 outbox (knowledge) 失败: {}", ex.getMessage());
        }
    }

    private boolean accessible(String accessLevel, String userRole) {
        if (accessLevel == null) return true;
        return switch (accessLevel.toUpperCase()) {
            case "PUBLIC" -> true;
            case "INTERNAL" -> "ADMIN".equals(userRole)
                    || "AGENT".equals(userRole)
                    || "USER".equals(userRole);
            case "ADMIN" -> "ADMIN".equals(userRole);
            default -> true;
        };
    }

    private String snippet(String content) {
        if (content == null) return "";
        if (content.length() <= 120) return content;
        return content.substring(0, 120) + "...";
    }
}