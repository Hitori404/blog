package com.example.blog.article.vo;

/**
 * 用于管理页分类树及编辑器选项。
 *
 * @param id 分类标识
 * @param parentId 父分类标识，顶层为 null
 * @param name 分类名称
 * @param version 当前分类版本
 * @param visible 本节点是否已勾选公开，实际展示仍取决于上级分类与已发布文章
 */
public record CategoryVO(long id, Long parentId, String name, long version, boolean visible) {
}
