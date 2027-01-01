package com.example.blog.contribution.vo;

import com.example.blog.contribution.enums.SubmissionStatus;

import java.time.LocalDateTime;

/**
 * @param id 投稿标识
 * @param username 投稿人账号
 * @param displayName 公开署名
 * @param title 投稿标题
 * @param summary 摘要，列表省略
 * @param content Markdown 正文，列表省略
 * @param status 审核状态
 * @param reason 退回原因，其他状态为空
 * @param version 当前版本
 * @param updatedAt 最近操作的本地时间
 * @param articleId 审核通过后生成的正式文章标识
 * @param visible 正式文章是否仍公开
 * @param privateArticle 是否有可以从本人投稿入口阅读的私密快照
 * @param categoryId codex 送审建议或发布后的实际归属，未分类或无权限时为空
 */
public record SubmissionVO(long id, String username, String displayName, String title, String summary,
                           String content, SubmissionStatus status, String reason, long version,
                           LocalDateTime updatedAt, Long articleId, boolean visible, boolean privateArticle,
                           Long categoryId) {
    /** 只有草稿和已退回的稿件可以编辑。 */
    public boolean editable() {
        return status == SubmissionStatus.DRAFT || status == SubmissionStatus.RETURNED;
    }
}
