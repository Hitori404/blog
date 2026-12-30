package com.example.blog.article.service.impl;

import com.example.blog.article.convert.ArticleConverter;
import com.example.blog.article.entity.PublishedArticle;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.mapper.CategoryMapper;
import com.example.blog.article.service.PublicCategoryService;
import com.example.blog.article.vo.ArticleCategoryVO;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.PublicCategoryPageVO;
import com.example.blog.article.vo.PublicCategoryVO;
import com.example.blog.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/** 统一公开目录、分类分页和文章入口的可见范围。 */
@Service
@RequiredArgsConstructor
public class PublicCategoryServiceImpl implements PublicCategoryService {
    private static final int PAGE_SIZE = 9;

    private final CategoryMapper categoryMapper;
    private final ArticleConverter articleConverter;

    /** {@inheritDoc} */
    @Override
    public List<PublicCategoryVO> listCategories() {
        return categoryMapper.listVisible(null);
    }

    /** {@inheritDoc} 分类权限、篇数与当前页共用同一个快照，避免移动文章时产生前后不一致的结果。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PublicCategoryPageVO pageArticles(long categoryId, int page) {
        if (page < 1) {
            throw new BusinessException(ArticleErrorCode.INVALID_PAGE);
        }
        List<PublicCategoryVO> categories = categoryMapper.listVisible(categoryId);
        if (categories.isEmpty()) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_NOT_FOUND);
        }
        PublicCategoryVO category = categories.getFirst();
        int totalPages = Math.toIntExact(Math.ceilDiv(category.total(), PAGE_SIZE));
        int currentPage = Math.min(page, totalPages);
        long offset = (long) (currentPage - 1) * PAGE_SIZE;
        List<PublishedArticle> rows = categoryMapper.pagePublished(categoryId, offset, PAGE_SIZE);
        ArticlePageVO posts = new ArticlePageVO(articleConverter.toPublishedSummaryVOList(rows),
                category.total(), currentPage, PAGE_SIZE, totalPages);
        return new PublicCategoryPageVO(category, posts);
    }

    /** {@inheritDoc} */
    @Override
    public Map<Long, ArticleCategoryVO> listArticleCategories(List<Long> articleIds) {
        return articleIds.isEmpty() ? Map.of() : categoryMapper.listArticleCategories(articleIds);
    }
}
