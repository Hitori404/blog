package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.CategoryVO;
import com.example.blog.support.PostgresTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 在隔离的 PostgreSQL 上验证公开分类的权限、发布快照与翻页。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class PublicCategoryIT {
    private final MockMvc mvc;
    private final CategoryService categories;
    private final ArticleService articles;

    @Autowired
    PublicCategoryIT(MockMvc mvc, CategoryService categories, ArticleService articles) {
        this.mvc = mvc;
        this.categories = categories;
        this.articles = articles;
    }

    @Test
    @DisplayName("阅读页左栏按发布时间从早到晚编号，同时发布时标识小的在前，分类列表仍显示最新文章在前")
    void numberShelfByPublicationTime(@Autowired JdbcTemplate jdbc) throws Exception {
        long category = categories.createCategory(new CategoryCreateDTO("源码解析", null, true)).id();
        ArticleVO latest = publish(category, "第三篇");
        ArticleVO first = publish(category, "第一篇");
        ArticleVO second = publish(category, "第二篇");
        // 刻意让发布顺序与建稿顺序不同，并固定相同发布时间下的次序。
        jdbc.update("UPDATE published_article SET published_at = TIMESTAMP '2020-01-01' WHERE article_id IN (?, ?)",
                first.id(), second.id());

        String html = mvc.perform(get("/articles/{id}", second.id())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String shelf = html.substring(html.indexOf("class=\"tree-posts\""), html.indexOf("</aside>"));
        assertThat(shelf).containsSubsequence(">01</span>", ">第一篇</span>", "aria-current=\"page\"",
                ">02</span>", ">第二篇</span>", ">03</span>", ">第三篇</span>");
        String listing = mvc.perform(get("/categories/{id}", category)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(listing).containsSubsequence(latest.title(), second.title(), first.title());
    }

    @Test
    @DisplayName("默认私有的上级隐藏整个分支，显式公开后首页、详情和分类页即时可见，撤回后隐藏空分类")
    void requireVisibleAncestors() throws Exception {
        CategoryVO parent = categories.createCategory(new CategoryCreateDTO("内部笔记", null));
        long child = categories.createCategory(new CategoryCreateDTO("<开发>", parent.id(), true)).id();
        ArticleVO article = publish(child, "Java 记录");
        String detail = "/articles/" + article.id();
        String childPage = "/categories/" + child;

        for (String path : List.of("/", "/categories")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("Java 记录"))))
                    .andExpect(content().string(not(containsString("内部笔记"))))
                    .andExpect(content().string(not(containsString("&lt;开发&gt;"))));
        }
        mvc.perform(get(detail)).andExpect(status().isNotFound());
        mvc.perform(get(detail).with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Java 记录")))
                .andExpect(content().string(not(containsString("内部笔记"))));
        mvc.perform(get(childPage)).andExpect(status().isNotFound());
        mvc.perform(put("/api/admin/categories/{id}", parent.id()).with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"技术","parentId":null,"version":1,"visible":true}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.visible").value(true));
        for (String path : List.of("/", "/search?q=Java", detail, "/categories")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("href=\"" + childPage + "\"")))
                    .andExpect(content().string(containsString("&lt;开发&gt;")));
        }
        mvc.perform(get(childPage)).andExpect(status().isOk())
                .andExpect(content().string(containsString("技术 / &lt;开发&gt;")));
        articles.unpublishArticle(article.id(), article.version());
        mvc.perform(get(childPage)).andExpect(status().isNotFound());
        mvc.perform(get("/categories")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("技术"))));
    }

    @Test
    @DisplayName("访客和管理员看到相同的公开书架、双链预览和引用，草稿与私有分类不出现在页面中")
    void showReaderFromPublishedSnapshots() throws Exception {
        long parent = categories.createCategory(new CategoryCreateDTO("技术", null, true)).id();
        long child = categories.createCategory(new CategoryCreateDTO("缓存", parent, true)).id();
        long hidden = categories.createCategory(new CategoryCreateDTO("内部目录", null)).id();
        publish(hidden, "内部文章");
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("目标", "公开摘要", "[[来源]]", child));
        ArticleVO target = articles.publishArticle(draft.id(), draft.version());
        articles.updateArticle(target.id(), new ArticleUpdateDTO("未发布标题", "私密摘要", "修改", target.version()));
        articles.createArticle(new ArticleCreateDTO("仅为草稿", "", "[[来源]]", child));
        ArticleVO source = articles.createArticle(new ArticleCreateDTO("来源", "", """
                [[目标|延伸阅读]]

                ```mermaid
                graph TD
                    A --> B
                ```
                """, child));
        articles.publishArticle(source.id(), source.version());

        String path = "/articles/" + source.id();
        byte[] visitor = mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/categories/" + parent + "\"")))
                .andExpect(content().string(containsString("href=\"/categories/" + child + "\"")))
                .andExpect(content().string(containsString("data-summary=\"公开摘要\"")))
                .andExpect(content().string(containsString(">延伸阅读</a>")))
                .andExpect(content().string(containsString("引用本文")))
                .andExpect(content().string(containsString("本文提到")))
                .andExpect(content().string(containsString("class=\"language-mermaid\"")))
                .andExpect(content().string(not(containsString("未发布标题"))))
                .andExpect(content().string(not(containsString("私密摘要"))))
                .andExpect(content().string(not(containsString("仅为草稿"))))
                .andExpect(content().string(not(containsString("内部目录"))))
                .andExpect(content().string(not(containsString("内部文章"))))
                .andReturn().getResponse().getContentAsByteArray();
        mvc.perform(get(path).with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(content().bytes(visitor));
    }

    @Test
    @DisplayName("父分类按发布时间分页汇总公开后代，仅展示发布快照，移动后重新统计篇数")
    void pagePublicDescendants() throws Exception {
        long parent = categories.createCategory(new CategoryCreateDTO("编程", null, true)).id();
        long child = categories.createCategory(new CategoryCreateDTO("Java", parent, true)).id();
        long hidden = categories.createCategory(new CategoryCreateDTO("仅后台", parent)).id();
        publish(hidden, "不参与分类");
        articles.createArticle(new ArticleCreateDTO("尚未发布", "", "", child));
        for (int i = 0; i < 9; i++) {
            publish(child, "公开文章" + i);
        }
        ArticleVO article = publish(parent, "发布时的标题");
        articles.updateArticle(article.id(), new ArticleUpdateDTO("草稿标题", "", "改动", article.version()));
        String page = "/categories/" + parent;
        mvc.perform(get(page)).andExpect(status().isOk())
                .andExpect(content().string(containsString("共 10 篇")))
                .andExpect(content().string(containsString("发布时的标题")))
                .andExpect(content().string(not(containsString("草稿标题"))))
                .andExpect(content().string(not(containsString("尚未发布"))))
                .andExpect(content().string(not(containsString("不参与分类"))))
                .andExpect(content().string(containsString(page + "?page=2")));
        mvc.perform(get(page).param("page", "2")).andExpect(status().isOk())
                .andExpect(content().string(containsString("公开文章0")));
        mvc.perform(get(page).param("page", "0")).andExpect(status().isBadRequest());
        articles.moveArticles(new ArticleMoveDTO(List.of(new ArticleMoveDTO.Source(article.id(), parent)), hidden));
        mvc.perform(get(page)).andExpect(status().isOk())
                .andExpect(content().string(containsString("共 9 篇")))
                .andExpect(content().string(not(containsString("发布时的标题"))));
    }

    @Test
    @DisplayName("公开开关拒绝字符串，旧客户端编辑分类未指定开关时保留原值")
    void validateVisibility() throws Exception {
        mvc.perform(post("/api/admin/categories").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"技术\",\"visible\":\"true\"}"))
                .andExpect(status().isBadRequest());
        long id = categories.createCategory(new CategoryCreateDTO("技术", null, true)).id();
        mvc.perform(put("/api/admin/categories/{id}", id).with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"随笔\",\"parentId\":null,\"version\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.visible").value(true));
    }

    private ArticleVO publish(long categoryId, String title) {
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO(title, "", "正文", categoryId));
        return articles.publishArticle(draft.id(), draft.version());
    }
}
