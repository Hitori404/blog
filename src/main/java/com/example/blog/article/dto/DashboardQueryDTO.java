package com.example.blog.article.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 管理页查询。全选使用相同条件但忽略分页区间。
 *
 * @param page 页码，从 1 开始
 * @param pageSize 每页最多 100 条，默认 30 条
 * @param q 标题或摘要字面子串，空白表示不限制
 * @param scope 全部、星标、未分类或包含后代的分类标识
 * @param status 全部、草稿、已公开、私密或有未发布修改
 */
public record DashboardQueryDTO(
        @Min(1) Integer page,
        @Min(1) @Max(100) Integer pageSize,
        @Size(max = 500) String q,
        @Pattern(regexp = "all|stars|unclassified|[1-9][0-9]{0,18}") String scope,
        @Pattern(regexp = "all|draft|public|private|modified") String status) {

    /** 缺省参数对应全部文章的第一页，允许按包含空格的原始搜索词提交。 */
    public DashboardQueryDTO {
        page = page == null ? 1 : page;
        pageSize = pageSize == null ? 30 : pageSize;
        q = q == null ? "" : q.strip();
        scope = scope == null ? "all" : scope;
        status = status == null ? "all" : status;
    }
}
