package com.example.blog.article;

import com.example.blog.article.cache.ArticleCache;
import com.example.blog.article.vo.DashboardCountsVO;
import com.example.blog.article.vo.PublishedArticleVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证并发回填、容量复用和重新发布同一标识时的缓存边界。 */
class ArticleCacheTest {
    private final ArticleCache cache = new ArticleCache();

    @Test
    @DisplayName("重复读取复用渲染结果，相同标识和时间的不同快照不混用")
    void renderOnlyCurrentContent() {
        LocalDateTime time = LocalDateTime.now();
        PublishedArticleVO first = new PublishedArticleVO(1, "标题", "", "已发布", time);
        PublishedArticleVO second = new PublishedArticleVO(1, "标题", "", "新版本", time);
        AtomicInteger calls = new AtomicInteger();
        assertThat(cache.render(first, text -> text + calls.incrementAndGet())).isEqualTo("已发布1");
        assertThat(cache.render(first, text -> text + calls.incrementAndGet())).isEqualTo("已发布1");
        assertThat(cache.render(second, text -> text + calls.incrementAndGet())).isEqualTo("新版本2");
    }

    @Test
    @DisplayName("后台统计失效前的在途查询不能覆盖提交后的结果")
    void avoidStaleCounts() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        DashboardCountsVO old = new DashboardCountsVO(0, 0, 0, Map.of());
        DashboardCountsVO updated = new DashboardCountsVO(1, 0, 1, Map.of());
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<DashboardCountsVO> reader = executor.submit(() -> cache.getCounts(() -> {
                entered.countDown();
                try {
                    if (!resume.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("等待统计刷新超时");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                return old;
            }));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            cache.countsChanged();
            resume.countDown();
            assertThat(reader.get(5, TimeUnit.SECONDS)).isEqualTo(old);
            assertThat(cache.getCounts(() -> updated)).isEqualTo(updated);
            assertThat(cache.getCounts(() -> old)).isEqualTo(updated);
        }
    }
}
