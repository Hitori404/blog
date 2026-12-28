package com.example.blog.article.enums;

import com.example.blog.common.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 文章读写和发布错误。公开查询不区分未发布与不存在的文章。 */
@Getter
@RequiredArgsConstructor
public enum ArticleErrorCode implements ErrorCode {
    /** 请求的文章或发布快照不存在。 */
    ARTICLE_NOT_FOUND(2001, "文章不存在", HttpStatus.NOT_FOUND),
    /** 另一窗口已修改该版本。 */
    VERSION_CONFLICT(2002, "文章已变更，请先复制当前内容再刷新页面", HttpStatus.CONFLICT),
    /** 空白内容可以保存为草稿，不能发布。 */
    EMPTY_CONTENT(2003, "请填写正文后再发布", HttpStatus.BAD_REQUEST),
    /** 撤回时找不到发布快照。 */
    NOT_PUBLISHED(2004, "文章尚未发布", HttpStatus.CONFLICT),
    /** 页码或每页数量超出取值范围。 */
    INVALID_PAGE(2005, "分页参数无效", HttpStatus.BAD_REQUEST);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;
}
