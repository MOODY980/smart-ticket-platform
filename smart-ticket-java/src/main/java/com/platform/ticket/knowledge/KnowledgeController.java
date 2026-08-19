package com.platform.ticket.knowledge;

import com.platform.ticket.common.Result;
import com.platform.ticket.knowledge.dto.AskRequest;
import com.platform.ticket.knowledge.dto.AskResponse;
import com.platform.ticket.security.LoginUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "知识问答 (Phase 3)")
@RestController
@RequestMapping("/knowledge")
@RequiredArgsConstructor
public class KnowledgeController {

    private final KnowledgeService knowledgeService;

    @Operation(summary = "基于知识库的问答 (RAG + 引用校验)")
    @PostMapping("/ask")
    @PreAuthorize("hasAnyRole('USER','AGENT','ADMIN')")
    public Result<AskResponse> ask(@Valid @RequestBody AskRequest req,
                                   @AuthenticationPrincipal LoginUser user) {
        AskResponse resp = knowledgeService.ask(
                req.getQuestion(),
                req.getCategory(),
                req.getTopK(),
                user.getRole(),
                user);
        return Result.success(resp);
    }
}