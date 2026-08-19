package com.platform.ticket.knowledge.dto;

import lombok.Data;

import java.util.List;

@Data
public class AskResponse {
    /** 本次问答 trace_id, 可用做后续引用审计 */
    private String askId;
    /** LLM 回答 (已剥离引用 [doc:N] 标识) */
    private String answer;
    /** 本次回答引用的知识 (经后端校验) */
    private List<CitationDto> citations;
    /** LLM 是否声称知识库无答案 */
    private boolean knowledgeMissing;
    /** 模型标识 */
    private String model;
    /** 总耗时 (毫秒) */
    private long latencyMs;
    /** LLM 推理耗时 (毫秒, 本地测量) */
    private long llmLatencyMs;
}