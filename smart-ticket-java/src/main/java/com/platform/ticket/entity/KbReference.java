package com.platform.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("kb_reference")
public class KbReference {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String askId;
    private Long chunkId;
    private Long documentId;
    private Integer version;
    private Integer rankPos;
    private BigDecimal relevanceScore;
    private LocalDateTime createdAt;
}