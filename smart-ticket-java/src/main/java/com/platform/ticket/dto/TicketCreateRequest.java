package com.platform.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TicketCreateRequest {
    @NotBlank(message = "标题不能为空")
    @Size(max = 255)
    private String title;

    private String description;

    @NotBlank(message = "优先级不能为空")
    private String priority;
}
