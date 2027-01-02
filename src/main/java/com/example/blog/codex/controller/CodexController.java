package com.example.blog.codex.controller;

import com.example.blog.codex.dto.CodexChatDTO;
import com.example.blog.codex.dto.CodexRequestDTO;
import com.example.blog.codex.service.CodexService;
import com.example.blog.common.result.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 仅面向管理员的写作建议接口。调用不会读取、保存或发布文章。 */
@RestController
@RequestMapping("/api/admin/codex")
@RequiredArgsConstructor
public class CodexController {

    private final CodexService codexService;

    /** 根据本轮问题与可选的原稿、历史返回 Markdown 回复，校验或生成失败时由统一异常处理器响应。 */
    @PostMapping("/chat")
    public Result<String> chat(@Valid @RequestBody CodexChatDTO request) {
        return Result.success(codexService.chat(request));
    }

    /** 根据非空正文返回三个候选标题，调用失败时由统一异常处理器响应。 */
    @PostMapping("/titles")
    public Result<List<String>> generateTitles(@Valid @RequestBody CodexRequestDTO request) {
        return Result.success(codexService.generateTitles(request.content()));
    }

    /** 根据非空正文生成摘要，调用失败时由统一异常处理器响应。 */
    @PostMapping("/summary")
    public Result<String> generateSummary(@Valid @RequestBody CodexRequestDTO request) {
        return Result.success(codexService.generateSummary(request.content()));
    }

    /** 只润色传入的正文或选区，调用失败时由统一异常处理器响应。 */
    @PostMapping("/polish")
    public Result<String> polishContent(@Valid @RequestBody CodexRequestDTO request) {
        return Result.success(codexService.polishContent(request.content()));
    }
}
