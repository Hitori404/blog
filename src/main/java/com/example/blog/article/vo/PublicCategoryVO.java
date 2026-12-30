package com.example.blog.article.vo;

/**
 * 有已发布文章的公开分类。
 *
 * @param id 分类标识
 * @param path 从顶层到本分类的完整公开路径，便于区分同名分类
 * @param total 当前分类及公开后代的已发布文章总数，大于零
 */
public record PublicCategoryVO(long id, String path, long total) {
}
