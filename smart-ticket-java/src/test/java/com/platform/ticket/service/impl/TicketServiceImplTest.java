package com.platform.ticket.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.platform.ticket.common.Constants;
import com.platform.ticket.dto.TicketAssignRequest;
import com.platform.ticket.dto.TicketCreateRequest;
import com.platform.ticket.entity.SysUser;
import com.platform.ticket.entity.Ticket;
import com.platform.ticket.entity.TicketStatusHistory;
import com.platform.ticket.enums.TicketStatus;
import com.platform.ticket.event.OutboxWriter;
import com.platform.ticket.event.dto.TicketEventPayload;
import com.platform.ticket.exception.BusinessException;
import com.platform.ticket.mapper.SysUserMapper;
import com.platform.ticket.mapper.TicketMapper;
import com.platform.ticket.mapper.TicketStatusHistoryMapper;
import com.platform.ticket.security.JwtUtil;
import com.platform.ticket.util.TicketNoGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TicketServiceImpl 单元测试.
 *
 * 覆盖:
 *   - create: INSERT ticket + 写 history + 写 outbox
 *   - assign: 状态机合法转换 (NEW -> ASSIGNED) 写 history + outbox
 *   - assign: 非法转换 CLOSED -> ASSIGNED 抛 BusinessException
 *   - assign: 非 ADMIN 抛 BusinessException (RBAC)
 *   - reassign: AGENT 转派必须 assignee=自己
 *   - process: USER 角色抛 BusinessException, 错误的 assignee 抛 BusinessException
 *   - close: CLOSED 状态不可再 close
 *   - close: turnaroundMs 计算
 *   - close: USER 角色不能关闭工单
 *   - TicketStatus.canTransitionTo 矩阵遍历
 */
@ExtendWith(MockitoExtension.class)
class TicketServiceImplTest {

    @Mock SysUserMapper userMapper;
    @Mock TicketMapper ticketMapper;
    @Mock TicketStatusHistoryMapper historyMapper;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtUtil jwtUtil;
    @Mock OutboxWriter outboxWriter;

    TicketServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new TicketServiceImpl(userMapper, ticketMapper, historyMapper,
                passwordEncoder, jwtUtil, outboxWriter);
    }

    // ──────────── State machine: complete matrix ────────────

    @ParameterizedTest
    @CsvSource({
            "NEW,        ASSIGNED,   true",
            "NEW,        CLOSED,     true",
            "NEW,        PROCESSING, false",
            "NEW,        REASSIGNED, false",
            "ASSIGNED,   PROCESSING, true",
            "ASSIGNED,   REASSIGNED, true",
            "ASSIGNED,   CLOSED,     true",
            "REASSIGNED, PROCESSING, true",
            "REASSIGNED, REASSIGNED, true",
            "REASSIGNED, CLOSED,     true",
            "PROCESSING, REASSIGNED, true",
            "PROCESSING, CLOSED,     true",
            "PROCESSING, ASSIGNED,   false",
            "CLOSED,     ASSIGNED,   false",
            "CLOSED,     PROCESSING, false",
            "CLOSED,     CLOSED,     false",
            "CLOSED,     REASSIGNED, false",
    })
    void shouldRespectTransitionMatrix(String from, String to, boolean expected) {
        // TicketStatus enum is at package com.platform.ticket.enums
        com.platform.ticket.enums.TicketStatus f =
                com.platform.ticket.enums.TicketStatus.valueOf(from);
        com.platform.ticket.enums.TicketStatus t =
                com.platform.ticket.enums.TicketStatus.valueOf(to);
        assertThat(f.canTransitionTo(t))
                .as("%s -> %s", from, to)
                .isEqualTo(expected);
    }

    // ──────────── create ────────────

    @Test
    void createShouldInsertTicketHistoryAndOutbox() {
        TicketCreateRequest req = new TicketCreateRequest();
        req.setTitle("VPN");
        req.setDescription("VPN 连不上");
        req.setPriority("HIGH");

        Ticket created = service.create(req, 4L, Constants.ROLE_USER);

        assertThat(created.getStatus()).isEqualTo("NEW");
        assertThat(created.getSubmitterId()).isEqualTo(4L);
        assertThat(created.getPriority()).isEqualTo("HIGH");
        assertThat(created.getTicketNo()).startsWith("T");
        verify(ticketMapper, times(1)).insert(any(Ticket.class));
        verify(historyMapper, times(1)).insert(any(TicketStatusHistory.class));
        verify(outboxWriter, times(1)).record(any(TicketEventPayload.class), eq("ticket.created"));
    }

    @Test
    void createShouldRejectInvalidPriority() {
        TicketCreateRequest req = new TicketCreateRequest();
        req.setTitle("VPN");
        req.setDescription("VPN 连不上");
        req.setPriority("NOT_A_PRIORITY");

        assertThatThrownBy(() -> service.create(req, 4L, Constants.ROLE_USER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法优先级");
    }

    // ──────────── assign (NEW -> ASSIGNED) ────────────

    @Test
    void assignShouldWorkForAdminOnNewTicket() {
        Ticket t = newTicket(1L, "NEW", null);
        when(ticketMapper.selectById(1L)).thenReturn(t);
        SysUser agent = agent(2L);
        when(userMapper.selectById(2L)).thenReturn(agent);

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(2L);
        req.setRemark("网络组");

        Ticket out = service.assign(1L, req, 1L, Constants.ROLE_ADMIN);

        assertThat(out.getAssigneeId()).isEqualTo(2L);
        assertThat(out.getStatus()).isEqualTo("ASSIGNED");
        verify(ticketMapper, times(1)).updateById(any(Ticket.class));
        verify(historyMapper, times(1)).insert(any(TicketStatusHistory.class));
        verify(outboxWriter, times(1)).record(any(TicketEventPayload.class), eq("ticket.assigned"));
    }

    @Test
    void assignShouldRejectNonAdmin() {
        Ticket t = newTicket(1L, "NEW", null);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(2L);

        assertThatThrownBy(() -> service.assign(1L, req, 1L, Constants.ROLE_AGENT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无此操作权限");
        verify(ticketMapper, never()).updateById(any(Ticket.class));
        verify(outboxWriter, never()).record(any(TicketEventPayload.class), anyString());
    }

    @Test
    void assignShouldRejectWhenAssigneeIsNotAgent() {
        Ticket t = newTicket(1L, "NEW", null);
        when(ticketMapper.selectById(1L)).thenReturn(t);
        SysUser user = new SysUser();
        user.setId(99L);
        user.setRole(Constants.ROLE_USER);
        when(userMapper.selectById(99L)).thenReturn(user);

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(99L);

        assertThatThrownBy(() -> service.assign(1L, req, 1L, Constants.ROLE_ADMIN))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("目标用户不是处理人");
    }

    @Test
    void assignShouldRejectIllegalTransitionFromClosed() {
        Ticket t = newTicket(1L, "CLOSED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);
        SysUser another = agent(3L);
        when(userMapper.selectById(3L)).thenReturn(another);

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(3L);

        assertThatThrownBy(() -> service.assign(1L, req, 1L, Constants.ROLE_ADMIN))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许分派");
    }

    // ──────────── reassign ────────────

    @Test
    void reassignShouldAllowAgentOnOwnTicket() {
        Ticket t = newTicket(1L, "ASSIGNED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);
        SysUser another = agent(3L);
        when(userMapper.selectById(3L)).thenReturn(another);

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(3L);
        req.setRemark("转给同事");

        Ticket out = service.reassign(1L, req, 2L, Constants.ROLE_AGENT);

        assertThat(out.getStatus()).isEqualTo("REASSIGNED");
        assertThat(out.getAssigneeId()).isEqualTo(3L);
    }

    @Test
    void reassignShouldRejectAgentNotAssignee() {
        Ticket t = newTicket(1L, "ASSIGNED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(3L);

        assertThatThrownBy(() -> service.reassign(1L, req, 99L, Constants.ROLE_AGENT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能转派自己处理的工单");
    }

    @Test
    void reassignShouldAllowAdminOnAnyTicket() {
        Ticket t = newTicket(1L, "PROCESSING", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);
        when(userMapper.selectById(3L)).thenReturn(agent(3L));

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(3L);

        Ticket out = service.reassign(1L, req, 1L, Constants.ROLE_ADMIN);
        assertThat(out.getStatus()).isEqualTo("REASSIGNED");
        assertThat(out.getAssigneeId()).isEqualTo(3L);
    }

    // ──────────── process ────────────

    @Test
    void processShouldBeAllowedForAssignedAgent() {
        Ticket t = newTicket(1L, "ASSIGNED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        Ticket out = service.process(1L, 2L, Constants.ROLE_AGENT);

        assertThat(out.getStatus()).isEqualTo("PROCESSING");
        verify(outboxWriter, times(1)).record(any(TicketEventPayload.class), eq("ticket.processed"));
    }

    @Test
    void processShouldBeRejectedByUser() {
        Ticket t = newTicket(1L, "ASSIGNED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        assertThatThrownBy(() -> service.process(1L, 4L, Constants.ROLE_USER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无此操作权限");
    }

    @Test
    void processShouldBeRejectedForNonAssigneeAgent() {
        Ticket t = newTicket(1L, "ASSIGNED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        assertThatThrownBy(() -> service.process(1L, 99L, Constants.ROLE_AGENT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能处理分配给自己的工单");
    }

    @Test
    void processShouldRejectIllegalTransitionFromClosed() {
        Ticket t = newTicket(1L, "CLOSED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        assertThatThrownBy(() -> service.process(1L, 2L, Constants.ROLE_AGENT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许开始处理");
    }

    // ──────────── close ────────────

    @Test
    void closeShouldWorkForAssignedAgent() {
        Ticket t = newTicket(1L, "PROCESSING", 2L);
        t.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        when(ticketMapper.selectById(1L)).thenReturn(t);

        Ticket out = service.close(1L, "重启 VPN 服务", 2L, Constants.ROLE_AGENT);

        assertThat(out.getStatus()).isEqualTo("CLOSED");
        assertThat(out.getClosedAt()).isNotNull();
        ArgumentCaptor<TicketEventPayload> cap = ArgumentCaptor.forClass(TicketEventPayload.class);
        verify(outboxWriter, times(1)).record(cap.capture(), eq("ticket.closed"));
        TicketEventPayload payload = cap.getValue();
        assertThat(payload.getRemark()).isEqualTo("重启 VPN 服务");
        assertThat(payload.getTurnaroundMs()).isNotNull();
        assertThat(payload.getTurnaroundMs().doubleValue()).isGreaterThan(0d);
    }

    @Test
    void closeShouldBeRejectedByUser() {
        Ticket t = newTicket(1L, "PROCESSING", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        assertThatThrownBy(() -> service.close(1L, "remark", 4L, Constants.ROLE_USER))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void closeShouldRejectClosedTicket() {
        Ticket t = newTicket(1L, "CLOSED", 2L);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        assertThatThrownBy(() -> service.close(1L, "remark", 1L, Constants.ROLE_ADMIN))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许关闭");
    }

    @Test
    void closeShouldRejectNewByAgentWhenNotAssigned() {
        // NEW -> CLOSED 是允许的状态转移, 但 AGENT 角色需要先被分派.
        // 这里用 AGENT 调用 NEW 状态工单的 close 应被角色校验拦截.
        Ticket t = newTicket(1L, "NEW", null);
        when(ticketMapper.selectById(1L)).thenReturn(t);

        // AGENT 角色: 第一个 assertCanAct 通过 (close 允许 AGENT),
        // 随后因 assigneeId=null 走到 "只能关闭分配给自己的工单"
        assertThatThrownBy(() -> service.close(1L, "remark", 2L, Constants.ROLE_AGENT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能关闭分配给自己的工单");
    }

    // ──────────── not-found ────────────

    @Test
    void shouldThrowWhenTicketNotFound() {
        when(ticketMapper.selectById(anyLong())).thenReturn(null);
        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(2L);

        assertThatThrownBy(() -> service.assign(99L, req, 1L, Constants.ROLE_ADMIN))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("工单不存在");
    }

    @Test
    void shouldThrowWhenAssigneeNotFound() {
        Ticket t = newTicket(1L, "NEW", null);
        when(ticketMapper.selectById(1L)).thenReturn(t);
        when(userMapper.selectById(anyLong())).thenReturn(null);

        TicketAssignRequest req = new TicketAssignRequest();
        req.setAssigneeId(99L);

        assertThatThrownBy(() -> service.assign(1L, req, 1L, Constants.ROLE_ADMIN))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("用户不存在");
    }

    // ──────────── helpers ────────────

    private Ticket newTicket(long id, String status, Long assigneeId) {
        Ticket t = new Ticket();
        t.setId(id);
        t.setTicketNo(TicketNoGenerator.generate());
        t.setTitle("VPN");
        t.setDescription("VPN 连不上");
        t.setPriority("HIGH");
        t.setStatus(status);
        t.setSubmitterId(4L);
        t.setAssigneeId(assigneeId);
        t.setCreatedAt(LocalDateTime.now().minusMinutes(10));
        return t;
    }

    private SysUser agent(long id) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setRole(Constants.ROLE_AGENT);
        u.setUsername("agent" + id);
        u.setStatus(1);
        return u;
    }

    @SuppressWarnings("unused")
    private static Wrapper<Ticket> anyWrapper() {
        return any();
    }
}
