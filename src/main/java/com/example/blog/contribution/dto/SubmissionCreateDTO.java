package com.example.blog.contribution.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 投稿不接受作者、分类、审核状态或发布权限。
 * @param title 非空标题，最长 200 字符
 * @param summary 可选摘要，最长 500 字符
 * @param content 可选 Markdown 正文，最长 10 万字符
 */
public record SubmissionCreateDTO(
        @NotBlank(message = "请填写标题") @Size(max = 200) String title,
        @Size(max = 500) String summary,
        @Size(max = 100_000) String content) {
    /** 与文章编辑器保持相同的标题和空值语义。 */
    public SubmissionCreateDTO {
        title = title == null ? null : title.strip();
        summary = summary == null ? "" : summary;
        content = content == null ? "" : content;
    }
}
