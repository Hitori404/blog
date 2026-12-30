package com.example.blog.article.vo;

/**
 * 后台版本对比所需的原始文本。
 * @param version 所选文章的版本号
 * @param title 当时保存的标题
 * @param summary 当时的摘要，允许为空字符串
 * @param content 未渲染的 Markdown，允许为空字符串
 */
public record ArticleRevisionVO(long version, String title, String summary, String content) {
}
