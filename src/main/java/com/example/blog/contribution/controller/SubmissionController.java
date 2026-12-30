package com.example.blog.contribution.controller;

import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.common.result.Result;
import com.example.blog.contribution.dto.SubmissionCreateDTO;
import com.example.blog.contribution.dto.SubmissionSubmitDTO;
import com.example.blog.contribution.service.SubmissionService;
import com.example.blog.contribution.vo.SubmissionVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;

/** 浏览器和自动化共用的作者入口，身份始终取自认证主体。 */
@RestController
@RequestMapping("/api/author/submissions")
@RequiredArgsConstructor
public class SubmissionController {
    private final SubmissionService submissions;

    /** 分页读取本人稿件列表，页码从 1 开始。 */
    @GetMapping
    public Result<List<SubmissionVO>> list(Principal user, @RequestParam(defaultValue = "1") int page) {
        return Result.success(submissions.listOwn(user.getName(), page));
    }

    /** 读取本人稿件详情，找不到时返回 404。 */
    @GetMapping("/{id}")
    public Result<SubmissionVO> get(Principal user, @PathVariable long id) {
        return Result.success(submissions.getOwn(user.getName(), id));
    }

    /** 创建草稿。自动任务可用同一请求键重试相同内容。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<SubmissionVO> create(Principal user, @Valid @RequestBody SubmissionCreateDTO dto,
            @RequestHeader(value = "Idempotency-Key", required = false) String requestKey) {
        return Result.success(submissions.create(user.getName(), dto, requestKey));
    }

    /** 完整保存指定版本的本人稿件，过期或只读时返回 409。 */
    @PutMapping("/{id}")
    public Result<SubmissionVO> update(Principal user, @PathVariable long id, @Valid @RequestBody ArticleUpdateDTO dto) {
        return Result.success(submissions.update(user.getName(), id, dto));
    }

    /** 按版本送审，可附带分类建议，禁止直接发布。 */
    @PostMapping("/{id}/submit")
    public Result<SubmissionVO> submit(Principal user, @PathVariable long id,
                                       @Valid @RequestBody SubmissionSubmitDTO dto) {
        return Result.success(submissions.submit(user.getName(), id, dto));
    }
}
