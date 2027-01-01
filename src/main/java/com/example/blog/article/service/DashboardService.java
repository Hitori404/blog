package com.example.blog.article.service;

import com.example.blog.article.dto.DashboardQueryDTO;
import com.example.blog.article.vo.DashboardCountsVO;
import com.example.blog.article.vo.DashboardPageVO;
import com.example.blog.article.vo.DashboardSelectionVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** 仅用于管理后台。无效查询拒绝执行，目标分类消失时报分类不存在。 */
public interface DashboardService {
    /** 按最近更新时间和文章标识倒序分页，超过末页时返回末页。 */
    DashboardPageVO pageArticles(@Valid @NotNull DashboardQueryDTO query);

    /** 返回全部匹配文章及全选当时的分类和版本，不读取标题和正文。 */
    List<DashboardSelectionVO> listSelection(@Valid @NotNull DashboardQueryDTO query);

    /** 统计全库的文章数量，父分类包含所有后代的文章。 */
    DashboardCountsVO getCounts();
}
