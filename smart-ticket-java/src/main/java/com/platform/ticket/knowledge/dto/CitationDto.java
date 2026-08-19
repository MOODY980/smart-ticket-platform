package com.platform.ticket.knowledge.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CitationDto {
    private Long documentId;
    private String documentTitle;
    private String documentCategory;
    private Integer version;
    private Long chunkId;
    private Integer chunkNo;
    private String snippet;
    private BigDecimal relevanceScore;
    private Integer rankPos;
}