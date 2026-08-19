package com.platform.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("kb_chunk")
public class KbChunk {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long documentId;
    private Integer version;
    private Integer chunkNo;
    private String content;
    /** Phase 6: 内容变体字段 (同义词/口语化问法). */
    private String questionVariants;
    private LocalDateTime createdAt;
}