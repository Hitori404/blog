package com.example.blog.article.service.impl;

import com.example.blog.article.TitleSearchPattern;
import com.example.blog.article.cache.ArticleCache;
import com.example.blog.article.convert.ArticleConverter;
import com.example.blog.article.dto.DashboardQueryDTO;
import com.example.blog.article.entity.Article;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.mapper.ArticleMapper;
import com.example.blog.article.mapper.DashboardFilter;
import com.example.blog.article.mapper.DashboardGroup;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.service.DashboardService;
import com.example.blog.article.vo.CategoryVO;
import com.example.blog.article.vo.DashboardCountsVO;
import com.example.blog.article.vo.DashboardPageVO;
import com.example.blog.article.vo.DashboardSelectionVO;
import com.example.blog.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 管理页查询只读草稿元数据，分页和全选均按同一套规则解析分类范围。 */
@Service
@Validated
@RequiredArgsConstructor
public class DashboardServiceImpl implements DashboardService {
    private final ArticleMapper articleMapper;
    private final ArticleConverter converter;
    private final CategoryService categoryService;
    private final ArticleCache articleCache;

    /** {@inheritDoc} 计数和当前页共享同一个读取快照。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DashboardPageVO pageArticles(DashboardQueryDTO query) {
        DashboardFilter filter = filter(query);
        long total = articleMapper.countDashboard(filter);
        int pages = Math.max(1, Math.toIntExact(Math.ceilDiv(total, query.pageSize())));
        int page = Math.min(query.page(), pages);
        long offset = (long) (page - 1) * query.pageSize();
        List<Article> drafts = total == 0 ? List.of() : articleMapper.pageDashboard(filter, offset, query.pageSize());
        return new DashboardPageVO(converter.toSummaryVOList(drafts), total, page, pages);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<DashboardSelectionVO> listSelection(DashboardQueryDTO query) {
        return articleMapper.listSelection(filter(query));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DashboardCountsVO getCounts() {
        return articleCache.getCounts(this::loadCounts);
    }

    private DashboardFilter filter(DashboardQueryDTO query) {
        List<Long> categoryIds = switch (query.scope()) {
            case "all", "stars", "unclassified" -> List.of();
            default -> descendantIds(query.scope());
        };
        return new DashboardFilter(query.scope(), query.status(),
                TitleSearchPattern.containsLiteral(query.q()), categoryIds);
    }

    /** 先批量获取分类，再按父节点展开所有后代，避免深层分类触发逐层 SQL。 */
    private List<Long> descendantIds(String scope) {
        long root;
        try {
            root = Long.parseLong(scope);
        } catch (NumberFormatException ex) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_NOT_FOUND, ex);
        }
        Map<Long, List<Long>> children = new HashMap<>();
        boolean found = false;
        for (CategoryVO category : categoryService.listCategories()) {
            found |= category.id() == root;
            children.computeIfAbsent(category.parentId(), key -> new ArrayList<>()).add(category.id());
        }
        if (!found) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_NOT_FOUND);
        }
        List<Long> ids = new ArrayList<>();
        ids.add(root);
        for (int i = 0; i < ids.size(); i++) {
            ids.addAll(children.getOrDefault(ids.get(i), List.of()));
        }
        return ids;
    }

    /** 只将各分类的直接篇数向上累计，避免重复计入已聚合的后代篇数。 */
    private DashboardCountsVO loadCounts() {
        Map<Long, Long> parents = new HashMap<>();
        for (CategoryVO category : categoryService.listCategories()) {
            parents.put(category.id(), category.parentId());
        }
        long total = 0;
        long starred = 0;
        long unclassified = 0;
        Map<Long, Long> counts = new HashMap<>();
        for (DashboardGroup group : articleMapper.countByCategory()) {
            total += group.total();
            starred += group.starred();
            if (group.categoryId() == null) {
                unclassified = group.total();
            }
            for (Long id = group.categoryId(); id != null; id = parents.get(id)) {
                counts.merge(id, group.total(), Long::sum);
            }
        }
        return new DashboardCountsVO(total, starred, unclassified, counts);
    }
}
