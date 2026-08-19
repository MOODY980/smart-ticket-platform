package com.platform.ticket.event.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.platform.ticket.event.DomainEvent;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/**
 * Phase 5: KbIndexed 事件载荷.
 *
 *  - action: INDEX / DELETE
 *  - chunkId: ES 文档主键 (== kb_chunk.id)
 *  - documentId / version / chunkNo / content / category / accessLevel: 索引内容
 *
 * 由 KbDocument/Chunk 的 service 在同一事务中写入 outbox,
 * 由 KbIndexConsumer 消费后落到 ES.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@SuperBuilder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class KbIndexedPayload extends DomainEvent {

    public static final String ACTION_INDEX = "INDEX";
    public static final String ACTION_DELETE = "DELETE";

    /** 动作: INDEX / DELETE. */
    private String action;

    private Long chunkId;
    private Long documentId;
    private Integer version;
    private Integer chunkNo;
    private String content;
    /**
     * Phase 6: 内容变体 (同义词/口语化问法), 用于多字段 BM25 提升召回率.
     */
    private String questionVariants;
    private String category;
    private String accessLevel;
}