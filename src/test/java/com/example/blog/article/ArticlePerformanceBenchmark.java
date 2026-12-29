package com.example.blog.article;

import com.example.blog.article.cache.ArticleCache;
import com.example.blog.support.PostgresTestDatabase;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** 仅手动指定 Failsafe 测试名时运行，使用独立 PostgreSQL 与合成文章测量服务端页面耗时。 */
@Slf4j
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never",
        "blog.examples=false", "blog.desktop=false"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ArticlePerformanceBenchmark {
    private static final int WARMUP_REQUESTS = 5;
    private static final int SAMPLE_COUNT = 30;
    private static final String PUBLIC_ROW = "class=\"post-card\"";
    private static final String ADMIN_ROW = "class=\"admin-row\"";
    private final MockMvc mvc;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ArticleCache cache;

    @Autowired
    ArticlePerformanceBenchmark(MockMvc mvc, JdbcTemplate jdbc, TransactionTemplate transactions, ArticleCache cache) {
        this.mvc = mvc;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.cache = cache;
    }

    @Test
    @DisplayName("合成文章从一万增至十万篇时，页面只渲染目标行并报告预热后的 P95 及响应大小")
    void benchmarkArticlePages() throws Exception {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).matches("blog_[a-f0-9]{32}");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article", Long.class)).isZero();
        jdbc.update("""
                INSERT INTO article_category (id, name, parent_id)
                SELECT n, '分类' || n, CASE WHEN n > 10 THEN 1 + (n - 11) / 9 END
                FROM generate_series(1, 100) AS categories(n)
                """);
        int previous = 0;
        for (int total : new int[]{10_000, 50_000, 100_000}) {
            addArticles(previous + 1, total);
            benchmarkScale(total);
            previous = total;
        }
    }

    /** 增量装载避免重复建库。每批与缓存失效使用同一提交边界，测量请求不共享测试事务。 */
    private void addArticles(int first, int last) {
        transactions.executeWithoutResult(status -> {
            int added = jdbc.update("""
                    INSERT INTO article (id, title, summary, content, version, created_at, updated_at, category_id, starred)
                    SELECT n, CASE
                               WHEN n % 5 = 0 THEN 'UNPUBLISHED-SYNTHETIC ' || n
                               WHEN n = 1 THEN 'BenchNeedle'
                               WHEN n % 4 = 0 THEN '随笔 ' || n
                               ELSE '技术记录 ' || n END,
                           '合成摘要 ' || n,
                           CASE WHEN n = 1 THEN repeat(E'## 阅读测试\\n\\n含有 **加粗段落** 的示例。\\n\\n', 100)
                                ELSE '合成正文' END,
                           1, TIMESTAMP '2024-01-01', TIMESTAMP '2024-01-01' + n * INTERVAL '1 minute',
                           1 + (n - 1) % 100, n % 23 = 0
                    FROM generate_series(?, ?) AS articles(n)
                    """, first, last);
            assertThat(added).isEqualTo(last - first + 1);
            int published = jdbc.update("""
                    INSERT INTO published_article (article_id, title, summary, content, version, published_at)
                    SELECT id, title, summary, content, version, updated_at
                    FROM article WHERE id BETWEEN ? AND ? AND id % 5 <> 0
                    """, first, last);
            assertThat(published).isEqualTo(added * 4 / 5);
            cache.publicationChanged(1L);
            cache.countsChanged();
        });
        jdbc.execute("ANALYZE article");
        jdbc.execute("ANALYZE published_article");
        jdbc.execute("ANALYZE article_category");
    }

    private void benchmarkScale(int total) throws Exception {
        measure(total, new Scenario("首页", () -> get("/"), PUBLIC_ROW, 9, "/articles/" + (total - 1)));
        measure(total, new Scenario("后台分页", () -> get("/admin").param("page", "2")
                .with(user("admin").roles("ADMIN")), ADMIN_ROW, 30, "data-total=\"" + total + "\""));
        measure(total, new Scenario("稀有搜索", () -> get("/search").param("q", "benchneedle"),
                PUBLIC_ROW, 1, "BenchNeedle"));
        measure(total, new Scenario("中文短词", () -> get("/search").param("q", "随笔"),
                PUBLIC_ROW, 9, "随笔 " + (total - 4)));
        measure(total, new Scenario("文章详情", () -> get("/articles/1"),
                "class=\"prose reading\"", 1, "<strong>加粗段落</strong>"));
        measure(total, new Scenario("分类切换", () -> get("/admin/rows").param("scope", "2")
                .with(user("admin").roles("ADMIN")), ADMIN_ROW, 30, "data-total=\"" + (total / 10) + "\""));
    }

    /** 仅计时真实过滤器、服务和模板处理过程。断言与统计在计时窗口之外，失败时不打印页面或会话。 */
    private void measure(int total, Scenario scenario) throws Exception {
        long[] durations = new long[SAMPLE_COUNT];
        long bytes = 0;
        for (int index = -WARMUP_REQUESTS; index < SAMPLE_COUNT; index++) {
            RequestBuilder request = scenario.request().get();
            long start = System.nanoTime();
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            long elapsed = System.nanoTime() - start;
            assertThat(response.getStatus()).as(scenario.name()).isEqualTo(200);
            String html = response.getContentAsString(StandardCharsets.UTF_8);
            assertThat(StringUtils.countOccurrencesOf(html, scenario.rowMarker()))
                    .as(scenario.name()).isEqualTo(scenario.expectedRows());
            assertThat(html.contains(scenario.expectedText())).as(scenario.name()).isTrue();
            if (!ADMIN_ROW.equals(scenario.rowMarker())) {
                assertThat(html.contains("UNPUBLISHED-SYNTHETIC")).as("公开页不可展示草稿").isFalse();
            }
            if (index >= 0) {
                durations[index] = elapsed;
                bytes += response.getContentAsByteArray().length;
            }
        }
        Arrays.sort(durations);
        long p95Nanos = durations[Math.ceilDiv(SAMPLE_COUNT * 95, 100) - 1];
        log.info("性能回归 文章数={} 场景={} 样本数={} P95毫秒={} 平均响应字节={} 行数={}",
                total, scenario.name(), SAMPLE_COUNT, Math.round(p95Nanos / 10_000.0) / 100.0,
                Math.round((double) bytes / SAMPLE_COUNT), scenario.expectedRows());
    }

    /** 单次页面操作及其行数、内容特征，使用新请求避免跨轮次复用会话。 */
    private record Scenario(String name, Supplier<RequestBuilder> request, String rowMarker,
                            int expectedRows, String expectedText) {
    }
}
