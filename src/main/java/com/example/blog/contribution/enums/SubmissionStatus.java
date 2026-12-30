package com.example.blog.contribution.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 稿件的持久化状态。审核后正式文章独立管理。 */
@Getter
@RequiredArgsConstructor
public enum SubmissionStatus {
    /** 作者可以编辑。 */
    DRAFT("草稿"),
    /** 锁定内容，等待管理员处理。 */
    PENDING("待审核"),
    /** 作者可以按意见修改。 */
    RETURNED("已退回"),
    /** 管理员已审核发布，原投稿只读。 */
    PUBLISHED("已发布");

    private final String label;
}
