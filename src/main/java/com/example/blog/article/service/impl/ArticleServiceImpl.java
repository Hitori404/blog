package com.example.blog.article.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.blog.article.convert.ArticleConverter;
import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.entity.Article;
import com.example.blog.article.entity.PublishedArticle;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.mapper.ArticleMapper;
import com.example.blog.article.mapper.PublishedArticleMapper;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.ArticleSummaryVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.PublishedArticleSummaryVO;
import com.example.blog.article.vo.PublishedArticleVO;
import com.example.blog.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.List;

/** 以草稿版本控制同一篇文章的并发修改，公开快照只在发布事务内更新。 */
@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class ArticleServiceImpl implements ArticleService {
    private static final int MAX_PAGE_SIZE = 100;

    private final ArticleMapper articleMapper;
    private final PublishedArticleMapper publishedMapper;
    private final ArticleConverter converter;
    private final CategoryService categoryService;

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArticleVO createArticle(ArticleCreateDTO dto) {
        categoryService.lockCategory(dto.categoryId());
        Article draft = converter.toEntity(dto);
        LocalDateTime now = LocalDateTime.now();
        draft.setVersion(1L);
        draft.setCreatedAt(now);
        draft.setUpdatedAt(now);
        articleMapper.insert(draft);
        log.info("已创建文章草稿，articleId={}", draft.getId());
        return converter.toVO(requireDraft(draft.getId()));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void moveArticles(ArticleMoveDTO dto) {
        categoryService.lockCategory(dto.targetId());
        int affected = articleMapper.moveArticles(dto.articles(), dto.targetId());
        if (affected != dto.articles().size()) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_CONFLICT);
        }
        log.info("已移动文章，数量={}，categoryId={}", affected, dto.targetId());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setStarred(long id, boolean starred) {
        int affected = articleMapper.update(Wrappers.<Article>lambdaUpdate()
                .eq(Article::getId, id).set(Article::getStarred, starred));
        if (affected != 1) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArticleVO updateArticle(long id, ArticleUpdateDTO dto) {
        advanceVersion(id, dto.version(), converter.toEntity(dto));
        return converter.toVO(requireDraft(id));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArticleVO publishArticle(long id, long version) {
        // 先用条件更新取得草稿行锁，再读取该版本的正文，防止发布另一窗口的修改。
        advanceVersion(id, version, new Article());
        Article draft = requireDraft(id);
        if (draft.getContent().isBlank()) {
            throw new BusinessException(ArticleErrorCode.EMPTY_CONTENT);
        }
        PublishedArticle snapshot = converter.toSnapshot(draft);
        int affected = draft.isPublished() ? publishedMapper.updateById(snapshot) : publishedMapper.insert(snapshot);
        if (affected != 1) {
            throw new BusinessException(ArticleErrorCode.VERSION_CONFLICT);
        }
        log.info("已发布文章，articleId={}，version={}", id, draft.getVersion());
        return converter.toVO(requireDraft(id));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArticleVO unpublishArticle(long id, long version) {
        advanceVersion(id, version, new Article());
        if (publishedMapper.deleteById(id) != 1) {
            throw new BusinessException(ArticleErrorCode.NOT_PUBLISHED);
        }
        log.info("已撤回文章，articleId={}", id);
        return converter.toVO(requireDraft(id));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteArticle(long id, long version) {
        // 仅删除指定版本，数据库外键同步清除对应的公开快照。
        int affected = articleMapper.delete(Wrappers.<Article>lambdaQuery()
                .eq(Article::getId, id).eq(Article::getVersion, version));
        checkAffectedRows(id, affected);
        log.info("已删除文章，articleId={}", id);
    }

    /** {@inheritDoc} */
    @Override
    public ArticleVO getArticle(long id) {
        return converter.toVO(requireDraft(id));
    }

    /** {@inheritDoc} */
    @Override
    public List<ArticleSummaryVO> listArticles() {
        return converter.toSummaryVOList(articleMapper.listWithPublication());
    }

    /** {@inheritDoc} */
    @Override
    public PublishedArticleVO getPublishedArticle(long id) {
        PublishedArticle snapshot = publishedMapper.selectById(id);
        if (snapshot == null) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
        return converter.toPublishedVO(snapshot);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ArticlePageVO pagePublishedArticles(String keyword, int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new BusinessException(ArticleErrorCode.INVALID_PAGE);
        }
        String term = keyword == null ? "" : keyword.strip();
        long total = publishedMapper.countByTitle(term);
        int totalPages = Math.toIntExact(Math.ceilDiv(total, pageSize));
        long offset = (long) (page - 1) * pageSize;
        List<PublishedArticleSummaryVO> items = offset >= total
                ? List.of()
                : converter.toPublishedSummaryVOList(publishedMapper.pageByTitle(term, offset, pageSize));
        return new ArticlePageVO(items, total, page, pageSize, totalPages);
    }

    /** 一条条件更新同时检查并递增版本。本事务结束前，其他写入无法越过这次检查。 */
    private void advanceVersion(long id, long version, Article changes) {
        changes.setUpdatedAt(LocalDateTime.now());
        changes.setVersion(version + 1);
        int affected = articleMapper.update(changes, Wrappers.<Article>lambdaUpdate()
                .eq(Article::getId, id).eq(Article::getVersion, version));
        checkAffectedRows(id, affected);
    }

    private void checkAffectedRows(long id, int affected) {
        if (affected == 1) {
            return;
        }
        if (!articleMapper.exists(Wrappers.<Article>lambdaQuery().eq(Article::getId, id))) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
        throw new BusinessException(ArticleErrorCode.VERSION_CONFLICT);
    }

    private Article requireDraft(long id) {
        Article draft = articleMapper.getWithPublication(id);
        if (draft == null) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
        return draft;
    }
}
