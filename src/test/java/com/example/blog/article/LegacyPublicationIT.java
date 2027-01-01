package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.support.PostgresTestDatabase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 从真实 V6 表结构升级，使用互不重叠的文章和独立提交验证匿名请求及缓存失效。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never"})
@Import({PostgresTestDatabase.class, LegacyPublicationIT.Upgrade.class})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class LegacyPublicationIT {
    private final MockMvc mvc;
    private final ArticleService articles;

    @Autowired
    LegacyPublicationIT(MockMvc mvc, ArticleService articles) {
        this.mvc = mvc;
        this.articles = articles;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Upgrade {
        @Bean
        FlywayMigrationStrategy upgradeFromSix() {
            return flyway -> {
                Flyway.configure().dataSource(flyway.getConfiguration().getDataSource()).target("6").load().migrate();
                JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                jdbc.update("""
                        INSERT INTO article_category(id, name, parent_id, visible) VALUES
                        (101, '隐藏根目录', NULL, false), (102, '隐藏子目录', 101, true),
                        (103, '隐藏孙目录', 102, true), (104, '其他内部目录', NULL, false),
                        (105, '待关闭分支', 101, true), (106, '分支末级', 105, true),
                        (107, '待移动分支', 101, true), (108, '移动末级', 107, true)
                        """);
                jdbc.update("""
                        INSERT INTO article(id, title, summary, content, version, created_at, updated_at, category_id)
                        SELECT n, '旧文草稿' || n, '', '未发布正文', 3, now(), now(),
                               CASE n WHEN 205 THEN 106 WHEN 206 THEN 108 ELSE 103 END
                        FROM generate_series(201, 208) AS n
                        """);
                jdbc.update("""
                        INSERT INTO published_article(article_id, title, summary, content, version, published_at)
                        SELECT id, '旧文快照' || id, '', '原始正文', CASE WHEN id = 208 THEN 3 ELSE 2 END, now() FROM article WHERE id <> 207
                        """);
                flyway.migrate();
            };
        }
    }

    @Test
    @DisplayName("原始快照可访问，隐藏祖先、同目录新文和未发布内容不可见，单篇私密立即清除缓存")
    void preserveOnlyPublishedSnapshot() throws Exception {
        String detail = "/articles/201";
        mvc.perform(get("/articles/207")).andExpect(status().isNotFound());
        articles.publishArticle(207, 3);
        mvc.perform(get("/articles/207")).andExpect(status().isNotFound());
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("旧文新增", "", "新增正文", 103L));
        articles.publishArticle(draft.id(), draft.version());
        mvc.perform(get("/articles/" + draft.id())).andExpect(status().isNotFound());
        articles.updateArticle(201, new ArticleUpdateDTO("旧文编辑", "", "未发布正文", 3L));
        for (String path : List.of("/", "/search?q=旧文", "/archive", detail)) {
            assertThat(page(path)).contains("旧文快照201").doesNotContain("旧文草稿", "旧文新增", "旧文编辑",
                    "未发布正文", "隐藏根目录", "隐藏子目录", "隐藏孙目录", "/categories/103");
        }
        assertThat(page(detail)).contains("原始正文");
        assertThat(page("/sitemap.xml")).contains(detail).doesNotContain("/articles/207", "/categories/103");
        assertThat(page("/categories")).doesNotContain("隐藏根目录", "隐藏子目录", "隐藏孙目录");
        for (long id : List.of(101L, 102L, 103L)) {
            mvc.perform(get("/categories/{id}", id)).andExpect(status().isNotFound());
        }

        assertThat(adminPage("/admin?status=public")).contains("旧文编辑", "旧快照公开，更新发布后受限");
        assertThat(adminPage("/admin?status=private")).doesNotContain("旧文编辑");
        assertThat(adminPage("/admin/editor?id=201")).contains("data-legacy-public=\"true\"");

        articles.setPrivacy(201, 4, true);
        assertThat(adminPage("/admin?status=private")).contains("旧文编辑");
        assertThat(adminPage("/admin/editor?id=201")).contains("data-legacy-public=\"false\"");
        mvc.perform(get(detail)).andExpect(status().isNotFound());
        mvc.perform(get(detail).with(user("admin").roles("ADMIN"))).andExpect(status().isOk());
        for (String path : List.of("/", "/search?q=旧文", "/archive", "/sitemap.xml")) {
            assertThat(page(path)).doesNotContain(detail, "旧文快照201");
        }
        articles.setPrivacy(201, 5, false);
        mvc.perform(get(detail)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("同版快照重复设置非私密只同步版本，设私密后不能恢复例外")
    void unchangedPrivacy() throws Exception {
        ArticleVO unchanged = articles.setPrivacy(208, 3, false);
        assertThat(unchanged.modified()).isFalse();
        assertThat(unchanged.legacyPublic()).isTrue();
        assertThat(page("/articles/208")).contains("旧文快照208");
        articles.setPrivacy(208, 4, true);
        articles.setPrivacy(208, 5, false);
        mvc.perform(get("/articles/208")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("重新发布及撤回后再发布均不得继承旧快照的例外")
    void expireOnReplacement() throws Exception {
        assertThat(page("/articles/202")).contains("旧文快照202");
        assertThat(page("/articles/203")).contains("旧文快照203");
        articles.publishArticle(202, 3);
        articles.unpublishArticle(203, 3);
        mvc.perform(get("/articles/203")).andExpect(status().isNotFound());
        articles.publishArticle(203, 4);
        mvc.perform(get("/articles/202")).andExpect(status().isNotFound());
        mvc.perform(get("/articles/203")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("文章换目录、祖先关闭或移动后即时失效，恢复原路径也不复活例外")
    void expireOnReorganization(@Autowired CategoryService categories) throws Exception {
        for (long id : List.of(204L, 205L, 206L)) {
            mvc.perform(get("/articles/{id}", id)).andExpect(status().isOk());
        }
        for (String path : List.of("/", "/search?q=旧文", "/archive", "/sitemap.xml")) {
            assertThat(page(path)).contains("/articles/204", "/articles/205", "/articles/206");
        }
        articles.moveArticles(new ArticleMoveDTO(List.of(new ArticleMoveDTO.Source(204L, 103L)), 104L));
        categories.updateCategory(105, new CategoryUpdateDTO("待关闭分支", 101L, 1L, false));
        categories.updateCategory(107, new CategoryUpdateDTO("待移动分支", 104L, 1L));
        for (long id : List.of(204L, 205L, 206L)) {
            mvc.perform(get("/articles/{id}", id)).andExpect(status().isNotFound());
        }
        for (String path : List.of("/", "/search?q=旧文", "/archive", "/sitemap.xml")) {
            assertThat(page(path)).doesNotContain("/articles/204", "/articles/205", "/articles/206",
                    "旧文快照204", "旧文快照205", "旧文快照206");
        }
        categories.updateCategory(105, new CategoryUpdateDTO("待关闭分支", 101L, 2L, true));
        mvc.perform(get("/articles/205")).andExpect(status().isNotFound());
    }

    private String adminPage(String path) throws Exception {
        return mvc.perform(get(path).with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String page(String path) throws Exception {
        return mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
