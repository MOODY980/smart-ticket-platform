package com.platform.ticket.event.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.platform.ticket.event.DomainEvent;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

/**
 * 知识问答事件载荷.
 */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
@SuperBuilder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class KnowledgeEventPayload extends DomainEvent {

    /** 提问 trace_id */
    private String askId;

    /** 问题文本 (脱敏后只保留前 100 字) */
    private String questionSnippet;

    /** 类目 (用户指定 / 命中最多) */
    private String category;

    /** 实际命中 chunk 数 */
    private Integer citationCount;

    /** 是否有引用 (即 LLM 是否成功引用) */
    private boolean knowledgeMissing;

    /** 总耗时 (ms) */
    private Long latencyMs;

    /** LLM 推理耗时 (ms) */
    private Long llmLatencyMs;

    /** 使用的模型 */
    private String model;
}