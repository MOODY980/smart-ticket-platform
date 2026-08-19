package com.platform.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("ticket_status_history")
public class TicketStatusHistory {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long ticketId;
    private String fromStatus;
    private String toStatus;
    private String action;
    private Long operatorId;
    private String operatorRole;
    private Long fromAssignee;
    private Long toAssignee;
    private String remark;
    private LocalDateTime createdAt;
}
