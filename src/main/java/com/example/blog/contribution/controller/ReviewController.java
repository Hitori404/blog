package com.example.blog.contribution.controller;

import com.example.blog.common.result.Result;
import com.example.blog.contribution.dto.PublishDTO;
import com.example.blog.contribution.dto.ReturnDTO;
import com.example.blog.contribution.service.SubmissionService;
import com.example.blog.contribution.vo.SubmissionVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 仅管理员可以处理待审稿件，审批基于预览时的确切版本。 */
@RestController
@RequestMapping("/api/admin/reviews")
@RequiredArgsConstructor
public class ReviewController {
    private final SubmissionService submissions;

    /** 退回并提供修改意见，过期版本返回 409。 */
    @PostMapping("/{id}/return")
    public Result<SubmissionVO> returnForChanges(@PathVariable long id, @Valid @RequestBody ReturnDTO dto) {
        return Result.success(submissions.returnForChanges(id, dto));
    }

    /** 审核并发布原文，任何冲突均不产生新文章。 */
    @PostMapping("/{id}/publish")
    public Result<SubmissionVO> publish(@PathVariable long id, @Valid @RequestBody PublishDTO dto) {
        return Result.success(submissions.publish(id, dto));
    }
}
