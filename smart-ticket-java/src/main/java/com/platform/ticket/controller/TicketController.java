package com.platform.ticket.controller;

import com.platform.ticket.common.PageResult;
import com.platform.ticket.common.Result;
import com.platform.ticket.dto.LoginRequest;
import com.platform.ticket.dto.LoginResponse;
import com.platform.ticket.dto.TicketAssignRequest;
import com.platform.ticket.dto.TicketCreateRequest;
import com.platform.ticket.dto.TicketDetailVO;
import com.platform.ticket.entity.Ticket;
import com.platform.ticket.security.LoginUser;
import com.platform.ticket.service.TicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "工单接口")
@RestController
@RequestMapping("/tickets")
@RequiredArgsConstructor
public class TicketController {

    private final TicketService ticketService;

    @Operation(summary = "提交工单")
    @PostMapping
    @PreAuthorize("hasAnyRole('USER','AGENT','ADMIN')")
    public Result<Ticket> create(@Valid @RequestBody TicketCreateRequest req,
                                 @AuthenticationPrincipal LoginUser user) {
        return Result.success(ticketService.create(req, user.getUserId(), user.getRole()));
    }

    @Operation(summary = "工单详情 + 状态历史")
    @GetMapping("/{id}")
    public Result<TicketDetailVO> detail(@PathVariable Long id) {
        return Result.success(ticketService.detail(id));
    }

    @Operation(summary = "工单分页列表")
    @GetMapping
    public Result<PageResult<Ticket>> page(@RequestParam(defaultValue = "1") long pageNum,
                                           @RequestParam(defaultValue = "10") long pageSize,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(required = false) Long assigneeId,
                                           @RequestParam(required = false) Long submitterId) {
        return Result.success(ticketService.page(pageNum, pageSize, status, keyword, assigneeId, submitterId));
    }

    @Operation(summary = "分派工单 (管理员)")
    @PostMapping("/{id}/assign")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Ticket> assign(@PathVariable Long id,
                                 @Valid @RequestBody TicketAssignRequest req,
                                 @AuthenticationPrincipal LoginUser user) {
        return Result.success(ticketService.assign(id, req, user.getUserId(), user.getRole()));
    }

    @Operation(summary = "转派工单 (处理人/管理员)")
    @PostMapping("/{id}/reassign")
    @PreAuthorize("hasAnyRole('ADMIN','AGENT')")
    public Result<Ticket> reassign(@PathVariable Long id,
                                   @Valid @RequestBody TicketAssignRequest req,
                                   @AuthenticationPrincipal LoginUser user) {
        return Result.success(ticketService.reassign(id, req, user.getUserId(), user.getRole()));
    }

    @Operation(summary = "开始处理 (处理人)")
    @PostMapping("/{id}/process")
    @PreAuthorize("hasRole('AGENT')")
    public Result<Ticket> process(@PathVariable Long id,
                                  @AuthenticationPrincipal LoginUser user) {
        return Result.success(ticketService.process(id, user.getUserId(), user.getRole()));
    }

    @Operation(summary = "关闭工单 (处理人/管理员)")
    @PostMapping("/{id}/close")
    @PreAuthorize("hasAnyRole('ADMIN','AGENT')")
    public Result<Ticket> close(@PathVariable Long id,
                                @RequestParam(required = false) String remark,
                                @AuthenticationPrincipal LoginUser user) {
        return Result.success(ticketService.close(id, remark, user.getUserId(), user.getRole()));
    }
}