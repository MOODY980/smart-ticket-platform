package com.platform.ticket.controller;

import com.platform.ticket.common.Result;
import com.platform.ticket.dto.LoginRequest;
import com.platform.ticket.dto.LoginResponse;
import com.platform.ticket.service.TicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Tag(name = "认证接口")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final TicketService ticketService;

    @Operation(summary = "登录获取 JWT")
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        return Result.success(ticketService.login(req));
    }
}