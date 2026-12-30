package com.example.blog.article.vo;

import java.util.List;

/**
 * 只保留本级或公开后代有已发布文章的书架分支。
 *
 * @param id 分类标识
 * @param name 公开名称
 * @param total 本级与所有公开后代的文章总数
 * @param children 直接子分类
 * @param articles 本级直属文章，按发布时间倒序
 */
public record ShelfCategoryVO(long id, String name, long total, List<ShelfCategoryVO> children, List<Entry> articles) {
    /**
     * 左侧书架中的文章入口。
     *
     * @param id 已发布文章标识
     * @param title 公开标题
     */
    public record Entry(long id, String title) {
    }
}
