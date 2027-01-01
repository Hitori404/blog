package com.example.blog.article.service.impl;

import com.example.blog.article.ArticleReferences;
import com.example.blog.article.Markdown;
import com.example.blog.article.cache.ArticleCache;
import com.example.blog.article.convert.ArticleConverter;
import com.example.blog.article.entity.PublishedArticle;
import com.example.blog.article.mapper.CategoryMapper;
import com.example.blog.article.mapper.PublishedArticleMapper;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.ReaderService;
import com.example.blog.article.vo.ArticleLinkVO;
import com.example.blog.article.vo.PublishedArticleVO;
import com.example.blog.article.vo.ReaderPageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 分类归属每次读当前可见路径，链接则仅由已发布的标题、摘要和正文决定。 */
@Service
@RequiredArgsConstructor
public class ReaderServiceImpl implements ReaderService {
    private final ArticleService articles;
    private final CategoryMapper categories;
    private final PublishedArticleMapper publications;
    private final ArticleConverter converter;
    private final ArticleCache cache;
    private final Markdown markdown;

    /** {@inheritDoc} 先核验当前文章仍存在，再按同一读事务的可见范围生成关联内容。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReaderPageVO getPage(long id) {
        long epoch = cache.publicationEpoch();
        PublishedArticleVO post = articles.getPublishedArticle(id);
        ArticleReferences links = post.privateArticle()
                ? privateReferences(post) : cache.references(epoch, this::loadReferences);
        List<ArticleLinkVO> mentions = links.mentions(id);
        String html = cache.render(post, mentions, text -> markdown.renderArticle(text, mentions));
        ReaderShelf shelf = new ReaderShelf(categories.listShelf(), id);
        return new ReaderPageVO(post, articles.getNeighbors(post), shelf.roots(), shelf.categoryPath(),
                mentions, links.backlinks(id), html);
    }

    /** 私密正文仍可链接公开文章。仅在当前请求解析，避免在公开文章的反向引用中暴露私密来源。 */
    private ArticleReferences privateReferences(PublishedArticleVO post) {
        List<String> titles = markdown.referencedTitles(post.content());
        return new ArticleReferences(Map.of(converter.toLinkVO(post), titles), publicTargets(titles));
    }

    /** 每个发布代次只解析候选正文。按标题批量匹配目标，不保留正文，也不逐篇访问数据库。 */
    private ArticleReferences loadReferences() {
        Map<ArticleLinkVO, List<String>> sources = new LinkedHashMap<>();
        Set<String> titles = new HashSet<>();
        publications.scanLinkSources(context -> {
            PublishedArticle snapshot = context.getResultObject();
            List<String> references = markdown.referencedTitles(snapshot.getContent());
            if (!references.isEmpty()) {
                sources.put(converter.toLinkVO(snapshot), references);
                titles.addAll(references);
            }
        });
        return new ArticleReferences(sources, publicTargets(titles));
    }

    private List<ArticleLinkVO> publicTargets(Collection<String> titles) {
        return titles.isEmpty() ? List.of() : publications.listUniqueTargets(titles.toArray(String[]::new));
    }
}
