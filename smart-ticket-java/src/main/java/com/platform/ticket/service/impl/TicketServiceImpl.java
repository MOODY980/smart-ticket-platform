package com.platform.ticket.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.platform.ticket.common.Constants;
import com.platform.ticket.common.PageResult;
import com.platform.ticket.dto.LoginRequest;
import com.platform.ticket.dto.LoginResponse;
import com.platform.ticket.dto.TicketAssignRequest;
import com.platform.ticket.dto.TicketCreateRequest;
import com.platform.ticket.dto.TicketDetailVO;
import com.platform.ticket.entity.SysUser;
import com.platform.ticket.entity.Ticket;
import com.platform.ticket.entity.TicketStatusHistory;
import com.platform.ticket.enums.TicketAction;
import com.platform.ticket.enums.TicketPriority;
import com.platform.ticket.enums.TicketStatus;
import com.platform.ticket.event.OutboxWriter;
import com.platform.ticket.event.dto.TicketEventPayload;
import com.platform.ticket.exception.BusinessException;
import com.platform.ticket.mapper.SysUserMapper;
import com.platform.ticket.mapper.TicketMapper;
import com.platform.ticket.mapper.TicketStatusHistoryMapper;
import com.platform.ticket.security.JwtUtil;
import com.platform.ticket.service.TicketService;
import com.platform.ticket.util.TicketNoGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class TicketServiceImpl implements TicketService {

    private final SysUserMapper userMapper;
    private final TicketMapper ticketMapper;
    private final TicketStatusHistoryMapper historyMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final OutboxWriter outboxWriter;

    @Override
    public LoginResponse login(LoginRequest req) {
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, req.getUsername()));
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            throw new BusinessException("账号已禁用");
        }
        if (!passwordEncoder.matches(req.getPassword(), user.getPassword())) {
            throw new BusinessException("密码错误");
        }
        LoginResponse resp = new LoginResponse();
        resp.setToken(jwtUtil.generate(user.getId(), user.getUsername(), user.getRole()));
        resp.setUserId(user.getId());
        resp.setUsername(user.getUsername());
        resp.setRealName(user.getRealName());
        resp.setRole(user.getRole());
        resp.setExpiresIn(jwtUtil.getExpirationSeconds());
        return resp;
    }

    @Override
    @Transactional
    public Ticket create(TicketCreateRequest req, Long operatorId, String role) {
        TicketPriority priority = parsePriority(req.getPriority());
        Ticket ticket = new Ticket();
        ticket.setTicketNo(TicketNoGenerator.generate());
        ticket.setTitle(req.getTitle());
        ticket.setDescription(req.getDescription());
        ticket.setPriority(priority.name());
        ticket.setStatus(TicketStatus.NEW.name());
        ticket.setSubmitterId(operatorId);
        ticket.setSlaDeadline(LocalDateTime.now().plus(priority.getSla()));
        ticketMapper.insert(ticket);

        recordHistory(ticket.getId(), null, TicketStatus.NEW, TicketAction.CREATE,
                operatorId, role, null, null, "工单创建");

        outboxWriter.record(buildTicketEvent(ticket, null, TicketStatus.NEW, TicketAction.CREATE,
                operatorId, role, null, null, "工单创建", null), "ticket.created");

        log.info("工单创建成功: {}", ticket.getTicketNo());
        return ticket;
    }

    @Override
    public TicketDetailVO detail(Long id) {
        Ticket ticket = mustGetTicket(id);
        List<TicketStatusHistory> histories = historyMapper.selectList(
                new LambdaQueryWrapper<TicketStatusHistory>()
                        .eq(TicketStatusHistory::getTicketId, id)
                        .orderByAsc(TicketStatusHistory::getCreatedAt));
        TicketDetailVO vo = new TicketDetailVO();
        vo.setTicket(ticket);
        vo.setHistory(histories);
        return vo;
    }

    @Override
    public PageResult<Ticket> page(long pageNum, long pageSize, String status, String keyword,
                                   Long assigneeId, Long submitterId) {
        Page<Ticket> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<Ticket> qw = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) qw.eq(Ticket::getStatus, status);
        if (keyword != null && !keyword.isBlank()) {
            qw.and(w -> w.like(Ticket::getTitle, keyword).or().like(Ticket::getDescription, keyword));
        }
        if (assigneeId != null) qw.eq(Ticket::getAssigneeId, assigneeId);
        if (submitterId != null) qw.eq(Ticket::getSubmitterId, submitterId);
        qw.orderByDesc(Ticket::getCreatedAt);
        Page<Ticket> result = ticketMapper.selectPage(page, qw);
        return PageResult.of(result.getTotal(), result.getCurrent(), result.getSize(), result.getRecords());
    }

    @Override
    @Transactional
    public Ticket assign(Long ticketId, TicketAssignRequest req, Long operatorId, String role) {
        Ticket ticket = mustGetTicket(ticketId);
        assertCanAct(role, Constants.ROLE_ADMIN);
        SysUser assignee = mustGetUser(req.getAssigneeId());
        if (!Constants.ROLE_AGENT.equals(assignee.getRole())) {
            throw new BusinessException("目标用户不是处理人");
        }

        TicketStatus from = TicketStatus.valueOf(ticket.getStatus());
        TicketStatus to = TicketStatus.ASSIGNED;
        if (!from.canTransitionTo(to)) {
            throw new BusinessException("当前状态 " + from.getDesc() + " 不允许分派");
        }

        Long oldAssignee = ticket.getAssigneeId();
        ticket.setAssigneeId(req.getAssigneeId());
        ticket.setStatus(to.name());
        ticketMapper.updateById(ticket);

        recordHistory(ticketId, from, to, TicketAction.ASSIGN,
                operatorId, role, oldAssignee, req.getAssigneeId(), req.getRemark());

        outboxWriter.record(buildTicketEvent(ticket, from, to, TicketAction.ASSIGN,
                operatorId, role, oldAssignee, req.getAssigneeId(), req.getRemark(), null),
                "ticket.assigned");

        return ticket;
    }

    @Override
    @Transactional
    public Ticket reassign(Long ticketId, TicketAssignRequest req, Long operatorId, String role) {
        Ticket ticket = mustGetTicket(ticketId);
        assertCanAct(role, Constants.ROLE_ADMIN, Constants.ROLE_AGENT);
        if (Constants.ROLE_AGENT.equals(role)) {
            if (ticket.getAssigneeId() == null || !ticket.getAssigneeId().equals(operatorId)) {
                throw new BusinessException("只能转派自己处理的工单");
            }
        }
        SysUser assignee = mustGetUser(req.getAssigneeId());
        if (!Constants.ROLE_AGENT.equals(assignee.getRole())) {
            throw new BusinessException("目标用户不是处理人");
        }

        TicketStatus from = TicketStatus.valueOf(ticket.getStatus());
        TicketStatus to = TicketStatus.REASSIGNED;
        if (!from.canTransitionTo(to)) {
            throw new BusinessException("当前状态 " + from.getDesc() + " 不允许转派");
        }

        Long oldAssignee = ticket.getAssigneeId();
        ticket.setAssigneeId(req.getAssigneeId());
        ticket.setStatus(to.name());
        ticketMapper.updateById(ticket);

        recordHistory(ticketId, from, to, TicketAction.REASSIGN,
                operatorId, role, oldAssignee, req.getAssigneeId(), req.getRemark());

        outboxWriter.record(buildTicketEvent(ticket, from, to, TicketAction.REASSIGN,
                operatorId, role, oldAssignee, req.getAssigneeId(), req.getRemark(), null),
                "ticket.reassigned");

        return ticket;
    }

    @Override
    @Transactional
    public Ticket process(Long ticketId, Long operatorId, String role) {
        Ticket ticket = mustGetTicket(ticketId);
        assertCanAct(role, Constants.ROLE_AGENT);
        if (!Constants.ROLE_AGENT.equals(role) || !operatorId.equals(ticket.getAssigneeId())) {
            throw new BusinessException("只能处理分配给自己的工单");
        }
        TicketStatus from = TicketStatus.valueOf(ticket.getStatus());
        TicketStatus to = TicketStatus.PROCESSING;
        if (!from.canTransitionTo(to)) {
            throw new BusinessException("当前状态 " + from.getDesc() + " 不允许开始处理");
        }
        ticket.setStatus(to.name());
        ticketMapper.updateById(ticket);
        recordHistory(ticketId, from, to, TicketAction.PROCESS,
                operatorId, role, ticket.getAssigneeId(), ticket.getAssigneeId(), null);

        outboxWriter.record(buildTicketEvent(ticket, from, to, TicketAction.PROCESS,
                operatorId, role, ticket.getAssigneeId(), ticket.getAssigneeId(), null, null),
                "ticket.processed");
        return ticket;
    }

    @Override
    @Transactional
    public Ticket close(Long ticketId, String remark, Long operatorId, String role) {
        Ticket ticket = mustGetTicket(ticketId);
        assertCanAct(role, Constants.ROLE_AGENT, Constants.ROLE_ADMIN);
        if (Constants.ROLE_AGENT.equals(role) && !operatorId.equals(ticket.getAssigneeId())) {
            throw new BusinessException("只能关闭分配给自己的工单");
        }
        TicketStatus from = TicketStatus.valueOf(ticket.getStatus());
        TicketStatus to = TicketStatus.CLOSED;
        if (!from.canTransitionTo(to)) {
            throw new BusinessException("当前状态 " + from.getDesc() + " 不允许关闭");
        }
        ticket.setStatus(to.name());
        ticket.setClosedAt(LocalDateTime.now());
        ticketMapper.updateById(ticket);
        recordHistory(ticketId, from, to, TicketAction.CLOSE,
                operatorId, role, ticket.getAssigneeId(), ticket.getAssigneeId(), remark);

        BigDecimal turnaroundMs = ticket.getCreatedAt() == null
                ? null
                : BigDecimal.valueOf(Duration.between(ticket.getCreatedAt(), LocalDateTime.now()).toMillis());

        outboxWriter.record(buildTicketEvent(ticket, from, to, TicketAction.CLOSE,
                operatorId, role, ticket.getAssigneeId(), ticket.getAssigneeId(), remark, turnaroundMs),
                "ticket.closed");
        return ticket;
    }

    private Ticket mustGetTicket(Long id) {
        Ticket t = ticketMapper.selectById(id);
        if (t == null) throw new BusinessException("工单不存在: " + id);
        return t;
    }

    private SysUser mustGetUser(Long id) {
        SysUser u = userMapper.selectById(id);
        if (u == null) throw new BusinessException("用户不存在: " + id);
        return u;
    }

    private TicketPriority parsePriority(String p) {
        try {
            return TicketPriority.valueOf(p.toUpperCase());
        } catch (Exception e) {
            throw new BusinessException("非法优先级: " + p);
        }
    }

    private void assertCanAct(String actual, String... allowed) {
        for (String r : allowed) if (r.equals(actual)) return;
        throw new BusinessException("当前角色 " + actual + " 无此操作权限");
    }

    private void recordHistory(Long ticketId, TicketStatus from, TicketStatus to, TicketAction action,
                               Long operatorId, String role, Long fromAssignee, Long toAssignee, String remark) {
        TicketStatusHistory h = new TicketStatusHistory();
        h.setTicketId(ticketId);
        h.setFromStatus(from == null ? null : from.name());
        h.setToStatus(to.name());
        h.setAction(action.name());
        h.setOperatorId(operatorId);
        h.setOperatorRole(role);
        h.setFromAssignee(fromAssignee);
        h.setToAssignee(toAssignee);
        h.setRemark(remark);
        h.setCreatedAt(LocalDateTime.now());
        historyMapper.insert(h);
    }

    /** 构造统一的工单事件载荷 (供 OutboxWriter 序列化) */
    private TicketEventPayload buildTicketEvent(Ticket ticket, TicketStatus from, TicketStatus to,
                                                TicketAction action, Long operatorId, String role,
                                                Long fromAssignee, Long toAssignee,
                                                String remark, BigDecimal turnaroundMs) {
        TicketEventPayload p = TicketEventPayload.builder()
                .eventType("Ticket" + toEventSuffix(action))
                .aggregateType("ticket")
                .aggregateId(ticket.getTicketNo())
                .occurredAt(LocalDateTime.now())
                .actorId(operatorId)
                .actorRole(role)
                .ticketId(ticket.getId())
                .ticketNo(ticket.getTicketNo())
                .title(ticket.getTitle())
                .priority(ticket.getPriority())
                .category(ticket.getCategory())
                .fromStatus(from == null ? null : from.name())
                .toStatus(to.name())
                .action(action.name())
                .fromAssignee(fromAssignee)
                .toAssignee(toAssignee)
                .slaDeadline(ticket.getSlaDeadline() == null ? null : ticket.getSlaDeadline().toString())
                .turnaroundMs(turnaroundMs)
                .remark(remark)
                .build();
        return p;
    }

    private String toEventSuffix(TicketAction action) {
        return switch (action) {
            case CREATE   -> "Created";
            case ASSIGN   -> "Assigned";
            case REASSIGN -> "Reassigned";
            case PROCESS  -> "Processed";
            case CLOSE    -> "Closed";
        };
    }
}