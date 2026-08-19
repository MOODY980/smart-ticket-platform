package com.platform.ticket.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class TicketAssignRequest {
    @NotNull(message = "处理人不能为空")
    private Long assigneeId;

    private String remark;
}
