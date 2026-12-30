package com.example.blog.contribution.enums;

import com.example.blog.common.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 投稿与账号管理的业务错误。 */
@Getter
@RequiredArgsConstructor
public enum ContributionErrorCode implements ErrorCode {
    /** 登录名已被使用。 */
    DUPLICATE(4001, "作者账号已存在", HttpStatus.CONFLICT),
    /** 作者不存在或已禁用。 */
    UNAVAILABLE(4002, "作者账号不可用", HttpStatus.CONFLICT),
    /** 稿件不存在或不属于当前作者。 */
    MISSING(4003, "找不到这篇稿件", HttpStatus.NOT_FOUND),
    /** 已被其他操作修改或已进入只读状态。 */
    CONFLICT(4004, "稿件版本或状态已变更，请刷新后查看", HttpStatus.CONFLICT),
    /** 空稿不能进入审核队列。 */
    EMPTY(4005, "请填写正文后再提交审核", HttpStatus.BAD_REQUEST),
    /** 自动任务重复使用相同标识提交不同稿件。 */
    REUSED_KEY(4006, "该投稿标识已用于其他内容，请核对已有稿件", HttpStatus.CONFLICT),
    /** 分类包含其他作者的稿件或管理员维护的独立文章。 */
    SHARED_CATEGORY(4007, "此分类有其他作者或管理员的文章，不能删除", HttpStatus.CONFLICT),
    /** 授权的顶层目录已被删除、移动或改名。 */
    CATEGORY_ROOT_MISSING(4008, "找不到顶层分类 codex，请联系管理员检查", HttpStatus.CONFLICT);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;
}
