package com.example.blog.article.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.blog.article.TitleSearchPattern;
import com.example.blog.article.cache.ArticleCache;
import com.example.blog.article.convert.ArticleConverter;
import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleDeleteDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.entity.Article;
import com.example.blog.article.entity.PublishedArticle;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.mapper.ArticleMapper;
import com.example.blog.article.mapper.PublicationCursor;
import com.example.blog.article.mapper.PublishedArticleMapper;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticleNeighborsVO;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.ArticleRevisionSummaryVO;
import com.example.blog.article.vo.ArticleRevisionVO;
import com.example.blog.article.vo.ArticleSummaryVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.PublishedArticleSummaryVO;
import com.example.blog.article.vo.PublishedArticleVO;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.common.exception.CommonErrorCode;
import com.example.blog.contribution.service.AuthorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** 以草稿版本控制同一篇文章的并发修改，快照正文只在发布事务内更新。 */
@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class ArticleServiceImpl implements ArticleService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final int WRITE_BATCH_SIZE = 200;

    private final ArticleMapper articleMapper;
    private final PublishedArticleMapper publishedMapper;
    private final ArticleConverter converter;
    private final CategoryService categoryService;
    private final ArticleCache articleCache;
    private final AuthorService authors;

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
        articleCache.countsChanged();
        log.info("已创建文章草稿，articleId={}", draft.getId());
        return converter.toVO(requireDraft(draft.getId()));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void moveArticles(ArticleMoveDTO dto) {
        categoryService.lockCategory(dto.targetId());
        List<ArticleMoveDTO.Source> sources = dto.articles().stream()
                .sorted(Comparator.comparingLong(ArticleMoveDTO.Source::id)).toList();
        // 分批前检查重复标识，防止同一文章在两批内被重复计数。任意一批冲突时整个事务回滚。
        for (int i = 1; i < sources.size(); i++) {
            if (sources.get(i).id().equals(sources.get(i - 1).id())) {
                throw new BusinessException(ArticleErrorCode.CATEGORY_CONFLICT);
            }
        }
        for (int start = 0; start < sources.size(); start += WRITE_BATCH_SIZE) {
            List<ArticleMoveDTO.Source> batch = sources.subList(start, Math.min(start + WRITE_BATCH_SIZE, sources.size()));
            if (articleMapper.moveArticles(batch, dto.targetId()) != batch.size()) {
                throw new BusinessException(ArticleErrorCode.CATEGORY_CONFLICT);
            }
        }
        articleCache.countsChanged();
        articleCache.visibilityChanged();
        log.info("已移动文章，数量={}，categoryId={}", sources.size(), dto.targetId());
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
        articleCache.countsChanged();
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
    public ArticleVO setPrivacy(long id, long version, boolean privateArticle) {
        Article changes = new Article();
        changes.setPrivateArticle(privateArticle);
        // 先锁定并递增文章版本，阻止旧窗口修改阅读范围或继续发布。
        advanceVersion(id, version, changes);
        // 仅同步原本与草稿一致的快照版本。存在未发布编辑时保留差异，绝不复制草稿内容。
        publishedMapper.update(Wrappers.<PublishedArticle>lambdaUpdate()
                .eq(PublishedArticle::getArticleId, id).eq(PublishedArticle::getVersion, version)
                .set(PublishedArticle::getVersion, version + 1));
        articleCache.publicationChanged(id);
        log.info("已更新文章阅读范围，articleId={}，privateArticle={}", id, privateArticle);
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
        articleCache.publicationChanged(id);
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
        articleCache.publicationChanged(id);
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
        articleCache.publicationChanged(id);
        articleCache.countsChanged();
        log.info("已删除文章，articleId={}", id);
    }

    /** {@inheritDoc} 分批控制 SQL 参数数量，所有批次共用一个事务和一次提交后的缓存失效。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteArticles(ArticleDeleteDTO dto) {
        List<ArticleDeleteDTO.Target> targets = dto.articles().stream()
                .sorted(Comparator.comparingLong(ArticleDeleteDTO.Target::id)).toList();
        List<Long> ids = targets.stream().map(ArticleDeleteDTO.Target::id).toList();
        if (ids.stream().distinct().count() != ids.size()) {
            throw new BusinessException(CommonErrorCode.INVALID);
        }
        for (int start = 0; start < targets.size(); start += WRITE_BATCH_SIZE) {
            int end = Math.min(start + WRITE_BATCH_SIZE, targets.size());
            List<ArticleDeleteDTO.Target> batch = targets.subList(start, end);
            if (articleMapper.deleteArticles(batch) != batch.size()) {
                throw new BusinessException(ArticleErrorCode.DELETE_CONFLICT);
            }
        }
        articleCache.publicationsChanged(ids);
        articleCache.countsChanged();
        log.info("已批量删除文章，数量={}", targets.size());
    }

    /** {@inheritDoc} */
    @Override
    public ArticleVO getArticle(long id) {
        return converter.toVO(requireDraft(id));
    }

    /** {@inheritDoc} */
    @Override
    public List<ArticleRevisionSummaryVO> listRevisions(long id) {
        List<ArticleRevisionSummaryVO> revisions = articleMapper.listRevisions(id);
        if (revisions.isEmpty()) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
        return revisions;
    }

    /** {@inheritDoc} */
    @Override
    public ArticleRevisionVO getRevision(long id, long version) {
        ArticleRevisionVO revision = articleMapper.getRevision(id, version);
        if (revision == null) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
        return revision;
    }

    /** {@inheritDoc} */
    @Override
    public List<ArticleSummaryVO> listArticles() {
        return converter.toSummaryVOList(articleMapper.listWithPublication());
    }

    /** {@inheritDoc} */
    @Override
    public PublishedArticleVO getPublishedArticle(long id) {
        Authentication login = SecurityContextHolder.getContext().getAuthentication();
        Set<String> roles = login == null || !login.isAuthenticated()
                ? Set.of() : AuthorityUtils.authorityListToSet(login.getAuthorities());
        // 文章页允许匿名浏览，不能只凭会话中的作者名授权。禁用再启用后旧会话仍须失效。
        String author = roles.contains("ROLE_AUTHOR") && authors.isCurrent(login.getPrincipal())
                ? login.getName() : null;
        PublishedArticle snapshot = publishedMapper.getReadable(id, roles.contains("ROLE_ADMIN"), author);
        if (snapshot == null) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
        return converter.toPublishedVO(snapshot);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ArticleNeighborsVO getNeighbors(PublishedArticleVO post) {
        return new ArticleNeighborsVO(neighbor(post, true), neighbor(post, false));
    }

    private PublishedArticleSummaryVO neighbor(PublishedArticleVO post, boolean previous) {
        PublicationCursor cursor = new PublicationCursor(post.publishedAt(), post.id(), previous);
        List<PublishedArticle> rows = publishedMapper.pageByTitle(null, 0, 1, cursor);
        return rows.isEmpty() ? null : converter.toPublishedSummaryVO(rows.getFirst());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ArticlePageVO pagePublishedArticles(String keyword, int page, int pageSize) {
        return pagePublishedArticles(keyword, page, pageSize, null);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ArticlePageVO pagePublishedArticles(String keyword, int page, int pageSize, String cursor) {
        if (page < 1 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new BusinessException(ArticleErrorCode.INVALID_PAGE);
        }
        String term = keyword == null ? "" : keyword.strip();
        String pattern = TitleSearchPattern.containsLiteral(term);
        if (pattern == null) {
            return articleCache.page(page, pageSize, cursor != null, () -> publishedMapper.countByTitle(null),
                    total -> loadPage(term, page, pageSize, cursor, total));
        }
        return loadPage(term, page, pageSize, cursor, publishedMapper.countByTitle(pattern));
    }

    private ArticlePageVO loadPage(String term, int page, int pageSize, String cursor, long total) {
        String pattern = TitleSearchPattern.containsLiteral(term);
        int totalPages = Math.toIntExact(Math.ceilDiv(total, pageSize));
        long offset = (long) (page - 1) * pageSize;
        if (offset >= total) {
            return new ArticlePageVO(List.of(), total, page, pageSize, totalPages);
        }
        PublicationCursor boundary = PublicationCursor.decode(cursor, term, page, pageSize);
        List<PublishedArticle> rows = publishedMapper.pageByTitle(pattern, offset, pageSize, boundary);
        if (boundary != null && rows.isEmpty()) {
            // 旧链接对应的快照已撤回或重新发布时，仍可按当前有效页码访问。
            rows = publishedMapper.pageByTitle(pattern, offset, pageSize, null);
        } else if (boundary != null && boundary.previous()) {
            // 先升序取得最靠近边界的前一页，再恢复所有公开页面的倒序展示。
            rows = rows.reversed();
        }
        List<PublishedArticleSummaryVO> items = converter.toPublishedSummaryVOList(rows);
        if (items.isEmpty()) {
            return new ArticlePageVO(items, total, page, pageSize, totalPages);
        }
        String previous = page > 1 ? PublicationCursor.encode(items.getFirst(), true, term, page - 1, pageSize) : null;
        String next = page < totalPages ? PublicationCursor.encode(items.getLast(), false, term, page + 1, pageSize) : null;
        return new ArticlePageVO(items, total, page, pageSize, totalPages, previous, next);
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
