package com.example.blog.article.cache;

import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.DashboardCountsVO;
import com.example.blog.article.vo.PublishedArticleVO;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** 单实例缓存。写事务不读写共享缓存，提交后递增代次，阻止旧查询回填当前结果。 */
@Component
public class ArticleCache {
    private static final Duration LIST_TTL = Duration.ofMinutes(10);
    private final AtomicLong publications = new AtomicLong();
    private final AtomicLong organization = new AtomicLong();
    private final Cache<Long, Rendered> rendered = Caffeine.newBuilder()
            .maximumWeight(256L * 1024 * 1024)
            .weigher((Long id, Rendered value) -> 2048 + 2 * (value.post().content().length() + value.html().length()))
            .expireAfterAccess(Duration.ofHours(1)).build();
    private final Cache<PageKey, ArticlePageVO> pages = Caffeine.newBuilder()
            .maximumWeight(32L * 1024 * 1024)
            .weigher((PageKey key, ArticlePageVO page) -> 1024 + 2048 * page.items().size())
            .expireAfterWrite(LIST_TTL).build();
    private final Cache<Long, Long> totals = Caffeine.newBuilder().maximumSize(1).expireAfterWrite(LIST_TTL).build();
    private final Cache<Long, DashboardCountsVO> counts = Caffeine.newBuilder()
            .maximumWeight(8L * 1024 * 1024)
            .weigher((Long key, DashboardCountsVO value) -> 128 + value.categories().size() * 128)
            .expireAfterWrite(LIST_TTL).build();

    /** 先查数据库确认文章仍公开，再复用相同快照的渲染结果。撤回后不从缓存返回旧正文。 */
    public String render(PublishedArticleVO post, Function<String, String> renderer) {
        if (writing()) {
            return renderer.apply(post.content());
        }
        return rendered.asMap().compute(post.id(), (id, hit) -> hit != null && hit.post().equals(post)
                ? hit : new Rendered(post, renderer.apply(post.content()))).html();
    }

    /** 只缓存无关键词的热门页。游标翻页共享已发布总数，过滤搜索不占用缓存。 */
    public ArticlePageVO page(int page, int size, boolean hasCursor, LongSupplier counter,
                              LongFunction<ArticlePageVO> loader) {
        if (writing()) {
            return loader.apply(counter.getAsLong());
        }
        long epoch = publications.get();
        Supplier<ArticlePageVO> read = () -> {
            long total = totals.get(epoch, key -> counter.getAsLong());
            ArticlePageVO result = loader.apply(total);
            // 缓存计数命中后、第一条列表 SQL 之前可能发生提交，在同一读事务内重取一致的计数。
            return publications.get() == epoch ? result : loader.apply(counter.getAsLong());
        };
        if (hasCursor || page > 10) {
            return read.get();
        }
        return pages.get(new PageKey(epoch, page, size), key -> read.get());
    }

    /** 返回全库分类、未分类和星标计数，写事务内始终从当前事务加载。 */
    public DashboardCountsVO getCounts(Supplier<DashboardCountsVO> loader) {
        return writing() ? loader.get() : counts.get(organization.get(), key -> loader.get());
    }

    /** 发布、撤回或删除后清除对应正文并使公开分页和总数同时失效。 */
    public void publicationChanged(long id) {
        afterCommit(() -> {
            publications.incrementAndGet();
            rendered.invalidate(id);
        });
    }

    /** 分类结构、归属、星标或文章数量变化后使统计失效。 */
    public void countsChanged() {
        afterCommit(organization::incrementAndGet);
    }

    private boolean writing() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }

    private void afterCommit(Runnable invalidate) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invalidate.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 仅在真实提交后执行，回滚保留已缓存的快照。 */
            @Override
            public void afterCommit() {
                invalidate.run();
            }
        });
    }

    private record Rendered(PublishedArticleVO post, String html) {
    }

    private record PageKey(long epoch, int page, int size) {
    }
}
