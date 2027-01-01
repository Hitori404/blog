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
    INVALID_PAGE(2005, "分页参数无效", HttpStatus.BAD_REQUEST),
    /** 分类已删除或标识无效。 */
    CATEGORY_NOT_FOUND(2006, "分类不存在，请重新选择", HttpStatus.NOT_FOUND),
    /** 同级分类名称重复。 */
    DUPLICATE_CATEGORY(2007, "同一级已有此分类，请换个名称", HttpStatus.CONFLICT),
    /** 移动分类会形成循环。 */
    CATEGORY_CYCLE(2008, "不能移动到自己或自己的子分类下", HttpStatus.CONFLICT),
    /** 不允许连带删除子分类。 */
    CATEGORY_HAS_CHILDREN(2009, "请先移走或删除子分类", HttpStatus.CONFLICT),
    /** 分类版本过期或文章的原归属已变化。 */
    CATEGORY_CONFLICT(2010, "文章或分类已变更，请刷新后重试", HttpStatus.CONFLICT),
    /** 批量删除时已有选中文章被修改或删除。 */
    DELETE_CONFLICT(2011, "所选文章已变更，本次未删除任何文章，请刷新后重新选择", HttpStatus.CONFLICT),
    /** 文件扩展名、UTF-8 编码或导出的元数据不正确。 */
    INVALID_MARKDOWN(2051, "请检查 Markdown 文件名、UTF-8 编码和文档头", HttpStatus.BAD_REQUEST),
    /** 限制批量传输的内存占用。 */
    TRANSFER_LIMIT(2052, "每批请选择 1 至 30 篇，每个文件最多 320 KiB", HttpStatus.BAD_REQUEST);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;
}
