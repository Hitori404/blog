package com.example.blog.article.vo;

import java.util.List;

/**
 * 后台分页结果。
 *
 * @param items 当前页草稿及其公开状态，不含正文
 * @param total 筛选后的总篇数
 * @param page 实际页码，越界时退至末页
 * @param totalPages 总页数，空列表保留第 1 页
 */
public record DashboardPageVO(List<ArticleSummaryVO> items, long total, int page, int totalPages) {
}
