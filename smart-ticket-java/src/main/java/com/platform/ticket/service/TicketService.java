package com.platform.ticket.service;

import com.platform.ticket.common.PageResult;
import com.platform.ticket.dto.LoginRequest;
import com.platform.ticket.dto.LoginResponse;
import com.platform.ticket.dto.TicketAssignRequest;
import com.platform.ticket.dto.TicketCreateRequest;
import com.platform.ticket.dto.TicketDetailVO;
import com.platform.ticket.entity.Ticket;
import com.platform.ticket.entity.TicketStatusHistory;

public interface TicketService {
    LoginResponse login(LoginRequest req);

    Ticket create(TicketCreateRequest req, Long operatorId, String role);

    TicketDetailVO detail(Long id);

    PageResult<Ticket> page(long pageNum, long pageSize, String status, String keyword, Long assigneeId, Long submitterId);

    Ticket assign(Long ticketId, TicketAssignRequest req, Long operatorId, String role);

    Ticket reassign(Long ticketId, TicketAssignRequest req, Long operatorId, String role);

    Ticket process(Long ticketId, Long operatorId, String role);

    Ticket close(Long ticketId, String remark, Long operatorId, String role);
}