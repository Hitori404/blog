package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleDeleteDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.service.DashboardService;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.ArticleRevisionSummaryVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.CategoryVO;
import com.example.blog.article.vo.DashboardCountsVO;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.support.PostgresTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 在真实提交边界验证已发布快照、缓存和跨页批量更新，不共享其他测试的数据源。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never",
        "spring.application.name=publication-consistency"})
@Import(PostgresTestDatabase.class)
class PublicationConsistencyIT {
    private final ArticleService articles;
    private final CategoryService categories;
    private final DashboardService dashboard;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;

    @Autowired
    PublicationConsistencyIT(ArticleService articles, CategoryService categories, DashboardService dashboard,
                             TransactionTemplate transactions, JdbcTemplate jdbc) {
        this.articles = articles;
        this.categories = categories;
        this.dashboard = dashboard;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    @Test
    @DisplayName("旧库草稿和发布稿版本不连续时只展示可还原的内容，撤回回滚不产生历史")
    void preserveExistingVersions() {
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO article (id, title, summary, content, version, created_at, updated_at)
                    VALUES (2030, '草稿', '', '仍在编辑', 8, now(), now())
                    """);
            jdbc.update("""
                    INSERT INTO published_article (article_id, title, summary, content, version, published_at)
                    VALUES (2030, '公开', '', '早期内容', 2, now())
                    """);
            assertThat(articles.listRevisions(2030)).extracting(ArticleRevisionSummaryVO::version)
                    .containsExactly(8L, 2L);
            articles.unpublishArticle(2030, 8);
            articles.updateArticle(2030, new ArticleUpdateDTO("新版本", "", "编辑完毕", 9L));
            assertThat(articles.listRevisions(2030)).extracting(ArticleRevisionSummaryVO::version)
                    .containsExactly(10L, 9L, 8L, 2L);
            assertThat(articles.getRevision(2030, 2).content()).isEqualTo("早期内容");
            assertThat(articles.getRevision(2030, 8).content()).isEqualTo("仍在编辑");
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_revision WHERE article_id = 2030", Long.class))
                .isZero();
    }

    @Test
    @DisplayName("公开分页只在提交后切换，事务内可见自己的写入，撤回或删除立即清空公开结果")
    void refreshAfterCommitOnly() {
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("初稿", "", "内容"));
        assertThat(home().total()).isZero();
        ArticleVO first = articles.publishArticle(draft.id(), draft.version());
        ArticlePageVO cached = home();
        assertThat(cached.total()).isOne();
        ArticleVO edit = articles.updateArticle(first.id(), new ArticleUpdateDTO("改稿", "", "新版", first.version()));
        assertThat(home().items().getFirst().title()).isEqualTo("初稿");
        transactions.executeWithoutResult(status -> {
            articles.unpublishArticle(edit.id(), edit.version());
            assertThat(home().total()).isZero();
            status.setRollbackOnly();
        });
        assertThat(home()).isSameAs(cached);
        ArticleVO second = articles.publishArticle(edit.id(), edit.version());
        assertThat(home().items().getFirst().title()).isEqualTo("改稿");
        ArticleVO withdrawn = articles.unpublishArticle(second.id(), second.version());
        assertThat(home().total()).isZero();
        ArticleVO last = articles.publishArticle(withdrawn.id(), withdrawn.version());
        assertThat(home().total()).isOne();
        articles.deleteArticle(last.id(), last.version());
        assertThat(home().total()).isZero();
    }

    @Test
    @DisplayName("批量删除遇到末批版本冲突时恢复前批，全部提交后才清理历史并刷新首页和后台计数")
    void deleteAcrossBatches() {
        long start = dashboard.getCounts().total();
        jdbc.update("""
                INSERT INTO article (id, title, summary, content, version, created_at, updated_at)
                SELECT n, '待删除', '', '内容', 1, now(), now() FROM generate_series(2001, 2201) AS source(n)
                """);
        articles.setStarred(2001, true);
        articles.publishArticle(2001, 1);
        List<ArticleDeleteDTO.Target> selected = LongStream.rangeClosed(2001, 2201)
                .mapToObj(id -> new ArticleDeleteDTO.Target(id, id == 2001 ? 2L : 1L)).toList();
        articles.updateArticle(2201, new ArticleUpdateDTO("有新版本", "", "修改", 1L));
        ArticlePageVO cachedPage = home();
        DashboardCountsVO cachedCounts = dashboard.getCounts();
        assertThat(cachedCounts.total()).isEqualTo(start + 201);

        assertThatThrownBy(() -> articles.deleteArticles(new ArticleDeleteDTO(selected)))
                .isInstanceOf(BusinessException.class);
        assertThat(articles.getPublishedArticle(2001).title()).isEqualTo("待删除");
        assertThat(articles.listRevisions(2001)).hasSize(2);
        assertThat(home()).isSameAs(cachedPage);
        assertThat(dashboard.getCounts()).isSameAs(cachedCounts);

        List<ArticleDeleteDTO.Target> refreshed = new ArrayList<>(selected);
        refreshed.set(200, new ArticleDeleteDTO.Target(2201L, 2L));
        articles.deleteArticles(new ArticleDeleteDTO(refreshed));
        assertThat(home().total()).isEqualTo(cachedPage.total() - 1);
        assertThat(dashboard.getCounts().total()).isEqualTo(start);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_revision WHERE article_id BETWEEN 2001 AND 2201",
                Long.class)).isZero();
    }

    @Test
    @DisplayName("跨批移动在最后一篇归属过期时全量回滚，成功后更新分类与星标统计")
    void rollBackEarlierBatchesOnConflict() {
        CategoryVO target = categories.createCategory(new CategoryCreateDTO("批量整理", null));
        long start = dashboard.getCounts().total();
        jdbc.update("""
                INSERT INTO article (id, title, summary, content, version, created_at, updated_at)
                SELECT n, '批量文章', '', '内容', 1, now(), now() FROM generate_series(1001, 1201) AS source(n)
                """);
        List<ArticleMoveDTO.Source> selected = LongStream.rangeClosed(1001, 1201)
                .mapToObj(id -> new ArticleMoveDTO.Source(id, null)).toList();
        ArticleMoveDTO.Source last = selected.getLast();
        articles.moveArticles(new ArticleMoveDTO(List.of(last), target.id()));
        assertThat(dashboard.getCounts().total()).isEqualTo(start + 201);
        ArticleMoveDTO batch = new ArticleMoveDTO(selected, target.id());
        assertThatThrownBy(() -> articles.moveArticles(batch)).isInstanceOf(BusinessException.class);
        assertThat(articles.getArticle(1001).categoryId()).isNull();
        assertThat(dashboard.getCounts().categories()).containsEntry(target.id(), 1L);
        articles.moveArticles(new ArticleMoveDTO(selected.subList(0, 200), target.id()));
        articles.setStarred(1001, true);
        assertThat(dashboard.getCounts().categories()).containsEntry(target.id(), 201L);
        assertThat(dashboard.getCounts().starred()).isOne();
        categories.deleteCategory(target.id(), target.version());
        assertThat(dashboard.getCounts().categories()).doesNotContainKey(target.id());
        assertThat(articles.getArticle(1001).categoryId()).isNull();
    }

    private ArticlePageVO home() {
        return articles.pagePublishedArticles("", 1, 9);
    }
}
