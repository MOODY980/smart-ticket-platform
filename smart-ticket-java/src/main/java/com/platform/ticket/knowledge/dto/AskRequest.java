package com.platform.ticket.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AskRequest {
    @NotBlank(message = "问题不能为空")
    @Size(max = 500)
    private String question;

    /** 限定检索类别 (NETWORK/HARDWARE/SOFTWARE/ACCOUNT/OTHER), 可选 */
    private String category;

    /** 返回 top K 引用, 默认 4, 上限 8 */
    private Integer topK;
}