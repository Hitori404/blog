package com.example.blog.article.service.impl;

import com.example.blog.article.mapper.PublishedArticleMapper;
import com.example.blog.article.service.SitemapService;
import com.example.blog.config.PublicSite;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** 按文章标识稳定分批，重新发布同一篇文章不会改变它在地图中的位置。 */
@Service
@RequiredArgsConstructor
public class SitemapServiceImpl implements SitemapService {
    // 每份地图最多五万个网址。首份还需列出首页与归档，所有分片按同一容量计算偏移量。
    private static final int ARTICLES_PER_FILE = 50_000 - 2;
    private static final String XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n";
    private static final String NAMESPACE = " xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n";
    private final PublishedArticleMapper publications;
    private final PublicSite site;

    /** {@inheritDoc} 篇数与标识读取同一快照，避免并发发布或撤回时把空分片当作有效地图。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<String> getSitemap(Integer part) {
        long files = Math.ceilDiv(publications.countByTitle(null), ARTICLES_PER_FILE);
        if (part == null) {
            return Optional.of(files > 1 ? index(files) : urls(0));
        }
        if (files <= 1 || part < 1 || part > files) {
            return Optional.empty();
        }
        return Optional.of(urls((part - 1L) * ARTICLES_PER_FILE));
    }

    private String index(long files) {
        StringBuilder xml = new StringBuilder(XML_HEADER).append("<sitemapindex").append(NAMESPACE);
        for (long part = 1; part <= files; part++) {
            xml.append("<sitemap><loc>").append(site.url("/sitemap-" + part + ".xml")).append("</loc></sitemap>\n");
        }
        return xml.append("</sitemapindex>\n").toString();
    }

    private String urls(long offset) {
        StringBuilder xml = new StringBuilder(XML_HEADER).append("<urlset").append(NAMESPACE);
        if (offset == 0) {
            appendUrl(xml, site.url("/"));
            appendUrl(xml, site.url("/archive"));
        }
        for (long id : publications.listPublishedIds(offset, ARTICLES_PER_FILE)) {
            appendUrl(xml, site.articleUrl(id));
        }
        return xml.append("</urlset>\n").toString();
    }

    private void appendUrl(StringBuilder xml, String url) {
        xml.append("<url><loc>").append(url).append("</loc></url>\n");
    }
}
