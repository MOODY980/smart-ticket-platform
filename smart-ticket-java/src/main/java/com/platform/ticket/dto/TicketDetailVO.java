package com.platform.ticket.dto;

import com.platform.ticket.entity.Ticket;
import com.platform.ticket.entity.TicketStatusHistory;
import lombok.Data;
import java.util.List;

@Data
public class TicketDetailVO {
    private Ticket ticket;
    private List<TicketStatusHistory> history;
}
