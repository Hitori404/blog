package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.vo.ArticleNeighborsVO;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.PublishedArticleSummaryVO;
import com.example.blog.support.PostgresTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 使用隔离数据库和真实模板核对公开检索、传统页码链接及游标翻页。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class PublishedPaginationIT {
    private final ArticleService service;
    private final JdbcTemplate jdbc;
    private final MockMvc mvc;

    @Autowired
    PublishedPaginationIT(ArticleService service, JdbcTemplate jdbc, MockMvc mvc) {
        this.service = service;
        this.jdbc = jdbc;
        this.mvc = mvc;
    }

    @Test
    @DisplayName("同一微秒发布时上下篇与首页顺序一致，首尾不循环")
    void adjacentArticlesAtSameTime() {
        publishSeries(3);
        ArticlePageVO page = service.pagePublishedArticles("", 1, 9);
        PublishedArticleSummaryVO first = page.items().getFirst();
        PublishedArticleSummaryVO middle = page.items().get(1);
        PublishedArticleSummaryVO last = page.items().getLast();

        assertThat(service.getNeighbors(service.getPublishedArticle(first.id())))
                .isEqualTo(new ArticleNeighborsVO(null, middle));
        assertThat(service.getNeighbors(service.getPublishedArticle(middle.id())))
                .isEqualTo(new ArticleNeighborsVO(first, last));
        assertThat(service.getNeighbors(service.getPublishedArticle(last.id())))
                .isEqualTo(new ArticleNeighborsVO(middle, null));
    }

    @Test
    @DisplayName("同一微秒发布的快照按标识倒序，前后游标与旧页码的结果一致")
    void seekInBothDirections() {
        publishSeries(5);
        ArticlePageVO first = service.pagePublishedArticles("测试", 1, 2);
        ArticlePageVO second = service.pagePublishedArticles("测试", 2, 2, first.nextCursor());
        ArticlePageVO last = service.pagePublishedArticles("测试", 3, 2, second.nextCursor());

        assertThat(first.previousCursor()).isNull();
        assertThat(first.nextCursor()).isNotBlank();
        assertThat(first.items()).extracting(PublishedArticleSummaryVO::title).containsExactly("测试5", "测试4");
        assertThat(second.items()).extracting(PublishedArticleSummaryVO::title).containsExactly("测试3", "测试2");
        assertThat(last.items()).extracting(PublishedArticleSummaryVO::title).containsExactly("测试1");
        assertThat(last.total()).isEqualTo(5);
        assertThat(last.totalPages()).isEqualTo(3);
        assertThat(last.nextCursor()).isNull();
        assertThat(last.previousCursor()).isNotBlank();
        assertThat(service.pagePublishedArticles("测试", 2, 2, last.previousCursor())).isEqualTo(second);
        assertThat(service.pagePublishedArticles("测试", 1, 2, second.previousCursor())).isEqualTo(first);
        assertThat(service.pagePublishedArticles("测试", 2, 2)).isEqualTo(second);
    }

    @Test
    @DisplayName("翻页前新发布文章时从原边界继续，旧页码仍按当前列表定位")
    void seekAfterNewPublication() {
        publishSeries(5);
        ArticlePageVO first = service.pagePublishedArticles(null, 1, 2);
        publish("最新");

        ArticlePageVO second = service.pagePublishedArticles("", 2, 2, first.nextCursor());
        assertThat(second.items()).extracting(PublishedArticleSummaryVO::title).containsExactly("测试3", "测试2");
        assertThat(service.pagePublishedArticles("", 2, 2).items())
                .extracting(PublishedArticleSummaryVO::title).containsExactly("测试4", "测试3");
    }

    @Test
    @DisplayName("无效游标及变更的搜索条件按旧页码处理，越界返回空页")
    void preserveNumberedPageLinks() {
        publishSeries(5);
        String cursor = service.pagePublishedArticles("测试", 1, 2).nextCursor();
        assertThat(service.pagePublishedArticles("测试", 2, 2, "invalid"))
                .isEqualTo(service.pagePublishedArticles("测试", 2, 2));
        assertThat(service.pagePublishedArticles("测试", 3, 2, cursor))
                .isEqualTo(service.pagePublishedArticles("测试", 3, 2));
        assertThat(service.pagePublishedArticles("测试", 2, 1, cursor))
                .isEqualTo(service.pagePublishedArticles("测试", 2, 1));
        publish("新测试");
        assertThat(service.pagePublishedArticles("试", 2, 2, cursor))
                .isEqualTo(service.pagePublishedArticles("试", 2, 2));
        assertThat(service.pagePublishedArticles("测试", Integer.MAX_VALUE, 2, cursor).items()).isEmpty();
    }

    @Test
    @DisplayName("百分号、下划线、转义符和反斜杠按字面匹配，短中文词可查且不会命中草稿或摘要")
    void searchLiteralPatterns() {
        publish("中文!%_\\Java");
        publish("中文!abcX\\Java");
        publish("中文!%X\\Java");
        service.createArticle(new ArticleCreateDTO("私有!%_\\Java", null, "正文"));

        ArticlePageVO matches = service.pagePublishedArticles("  !%_\\JAVA  ", 1, 9);
        assertThat(matches.total()).isEqualTo(1);
        assertThat(matches.items()).extracting(PublishedArticleSummaryVO::title).containsExactly("中文!%_\\Java");
        assertThat(service.pagePublishedArticles("文", 1, 9).total()).isEqualTo(3);
        assertThat(service.pagePublishedArticles("摘要", 1, 9).total()).isZero();
    }

    @Test
    @DisplayName("公开模板保留页码和关键词，下一页链接携带游标并可返回")
    void renderSearchLinks() throws Exception {
        publishSeries(10);
        ArticlePageVO first = service.pagePublishedArticles("测试", 1, 9);
        mvc.perform(get("/search").param("q", "测试"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("page=2")))
                .andExpect(content().string(containsString("q=")))
                .andExpect(content().string(containsString("cursor=" + first.nextCursor())));
        mvc.perform(get("/").param("q", "测试").param("page", "2").param("cursor", first.nextCursor()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2 / 2")))
                .andExpect(content().string(containsString("测试1")))
                .andExpect(content().string(not(containsString("测试2"))))
                .andExpect(content().string(containsString("page=1")));
    }

    private void publishSeries(int count) {
        for (int index = 1; index <= count; index++) {
            publish("测试" + index);
        }
        jdbc.update("""
                UPDATE published_article SET published_at = TIMESTAMP '2020-05-06 12:00:00.123456'
                WHERE title LIKE '测试%'
                """);
    }

    private void publish(String title) {
        ArticleVO draft = service.createArticle(new ArticleCreateDTO(title, "摘要", "正文"));
        service.publishArticle(draft.id(), draft.version());
    }
}
