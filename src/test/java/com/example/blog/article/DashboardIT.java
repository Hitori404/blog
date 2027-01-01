package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.support.PostgresTestDatabase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 使用真实后台页面、片段和全选接口验证分页、筛选与权限。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
@WithMockUser(roles = "ADMIN")
class DashboardIT {
    private static final String SELECTION = "/api/admin/articles/selection";
    private static final String DELETE_BATCH = "/api/admin/articles/batch";
    private final MockMvc mvc;
    private final ArticleService articles;
    private final CategoryService categories;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    @Autowired
    DashboardIT(MockMvc mvc, ArticleService articles, CategoryService categories, JdbcTemplate jdbc, ObjectMapper json) {
        this.mvc = mvc;
        this.articles = articles;
        this.categories = categories;
        this.jdbc = jdbc;
        this.json = json;
    }

    @Test
    @DisplayName("按全选时的版本跨页删除草稿和发布稿，不会删除随后新增的匹配文章")
    void deleteOriginalSelection() throws Exception {
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("删除测试一", "", "内容"));
        ArticleVO published = articles.publishArticle(draft.id(), draft.version());
        ArticleVO other = articles.createArticle(new ArticleCreateDTO("删除测试二", "", "内容"));
        mvc.perform(get("/admin")).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"batch-delete\"")));
        byte[] response = mvc.perform(get(SELECTION).param("q", "删除测试").param("pageSize", "1").param("page", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].version", containsInAnyOrder(1, 2)))
                .andReturn().getResponse().getContentAsByteArray();
        ArticleVO later = articles.createArticle(new ArticleCreateDTO("删除测试三", "", "内容"));
        String body = "{\"articles\":" + json.readTree(response).get("data") + "}";
        mvc.perform(delete(DELETE_BATCH).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/articles/{id}", published.id())).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/articles/{id}/revisions", other.id())).andExpect(status().isNotFound());
        assertThat(articles.getArticle(later.id()).title()).isEqualTo(later.title());
    }

    @Test
    @DisplayName("批量删除要求管理员和防伪令牌，拒绝空选、非法标识、重复项和过期版本")
    void protectBatchDeletion() throws Exception {
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("保留的文章", "", "内容"));
        String entry = "{\"id\":" + draft.id() + ",\"version\":1}";
        String body = "{\"articles\":[" + entry + "]}";
        mvc.perform(delete(DELETE_BATCH).with(anonymous()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isUnauthorized());
        mvc.perform(delete(DELETE_BATCH).with(user("writer").roles("AUTHOR")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(delete(DELETE_BATCH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        for (String items : List.of("", "null", "{\"id\":0,\"version\":1}", "{\"id\":1,\"version\":1.5}",
                "{\"id\":1}", entry + "," + entry)) {
            mvc.perform(delete(DELETE_BATCH).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"articles\":[" + items + "]}")).andExpect(status().isBadRequest());
        }
        articles.publishArticle(draft.id(), draft.version());
        mvc.perform(delete(DELETE_BATCH).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        assertThat(articles.getPublishedArticle(draft.id()).title()).isEqualTo(draft.title());
    }

    @Test
    @DisplayName("在第二页全选，移动时跨页保留原归属且不会误移后来新增的匹配文章")
    void moveOnlyOriginalSelection() throws Exception {
        long category = categories.createCategory(new CategoryCreateDTO("新归属", null)).id();
        ArticleVO first = articles.createArticle(new ArticleCreateDTO("跨页一", "", ""));
        ArticleVO second = articles.createArticle(new ArticleCreateDTO("跨页二", "", ""));
        byte[] response = mvc.perform(get(SELECTION).param("q", "跨页").param("pageSize", "1").param("page", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(2)))
                .andReturn().getResponse().getContentAsByteArray();
        ArticleMoveDTO.Source[] sources = json.treeToValue(json.readTree(response).get("data"),
                ArticleMoveDTO.Source[].class);
        ArticleVO later = articles.createArticle(new ArticleCreateDTO("跨页三", "", ""));
        ArticleMoveDTO move = new ArticleMoveDTO(List.of(sources), category);
        mvc.perform(put("/api/admin/articles/category").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(move)))
                .andExpect(status().isOk());
        assertThat(articles.getArticle(first.id()).categoryId()).isEqualTo(category);
        assertThat(articles.getArticle(second.id()).categoryId()).isEqualTo(category);
        assertThat(articles.getArticle(later.id()).categoryId()).isNull();
    }

    @Test
    @DisplayName("同一更新时间按标识倒序分页，超出末页时回退，全选仅返回命中项的标识、分类和版本")
    void pageAndSelectAllResults() throws Exception {
        List<Long> ids = new ArrayList<>();
        for (int i = 1; i <= 31; i++) {
            ArticleVO created = articles.createArticle(new ArticleCreateDTO("分页-" + i + "#", "隐藏摘要", "隐藏正文"));
            ids.add(created.id());
        }
        jdbc.update("UPDATE article SET updated_at = ? WHERE title LIKE '分页-%'",
                Timestamp.valueOf("2025-03-04 05:06:07"));
        mvc.perform(get("/admin").param("q", "分页-")).andExpect(status().isOk())
                .andExpect(content().string(containsString("分页-31#")))
                .andExpect(content().string(containsString("分页-2#")))
                .andExpect(content().string(not(containsString("分页-1#"))))
                .andExpect(content().string(not(containsString("隐藏正文"))))
                .andExpect(content().string(not(containsString("隐藏摘要"))));
        mvc.perform(get("/admin/rows").param("q", "分页-").param("page", "99"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data-page=\"2\"")))
                .andExpect(content().string(containsString("分页-1#")))
                .andExpect(content().string(not(containsString("分页-2#"))))
                .andExpect(content().string(not(containsString("<body"))));
        mvc.perform(get(SELECTION).param("q", "分页-").param("page", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(31)))
                .andExpect(jsonPath("$.data[0].id").value(ids.getLast()))
                .andExpect(jsonPath("$.data[30].id").value(ids.getFirst()))
                .andExpect(jsonPath("$.data[0].categoryId").hasJsonPath())
                .andExpect(jsonPath("$.data[0].title").doesNotHaveJsonPath());
    }

    @Test
    @DisplayName("父分类含所有后代，状态和字面搜索叠加，侧栏统计独立于筛选")
    void combineScopeStatusAndLiteralSearch() throws Exception {
        long root = categories.createCategory(new CategoryCreateDTO("根", null)).id();
        long middle = categories.createCategory(new CategoryCreateDTO("中", root)).id();
        long child = categories.createCategory(new CategoryCreateDTO("叶", middle)).id();
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("命中文章", "", "正文", child));
        ArticleVO published = articles.publishArticle(draft.id(), draft.version());
        articles.updateArticle(draft.id(), new ArticleUpdateDTO("命中文章", "Java 100%_!", "正文", published.version()));
        articles.setStarred(draft.id(), true);
        articles.createArticle(new ArticleCreateDTO("其他草稿", "java 100XY!", "", root));
        articles.createArticle(new ArticleCreateDTO("未分类草稿", "java 100%_!", ""));
        mvc.perform(get("/admin/rows").param("scope", Long.toString(root)).param("status", "modified")
                        .param("q", " JAVA 100%_! "))
                .andExpect(status().isOk()).andExpect(content().string(containsString("命中文章")))
                .andExpect(content().string(containsString("data-total=\"1\"")))
                .andExpect(content().string(containsString("data-count-key=\"" + root + "\">2</span>")));
        mvc.perform(get(SELECTION).param("scope", Long.toString(root)).param("q", "java 100%_!"))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].categoryId").value(child));
        mvc.perform(get(SELECTION).param("scope", "stars").param("status", "public"))
                .andExpect(jsonPath("$.data", hasSize(0)));
        mvc.perform(get(SELECTION).param("scope", "stars").param("status", "private"))
                .andExpect(jsonPath("$.data", hasSize(1))).andExpect(jsonPath("$.data[0].id").value(draft.id()));
        mvc.perform(get(SELECTION).param("scope", "unclassified").param("status", "draft"))
                .andExpect(jsonPath("$.data", hasSize(1)));
    }

    @Test
    @DisplayName("后台片段与全选接口拒绝匿名读取，错误参数不能退化为全库查询")
    void protectDashboard() throws Exception {
        mvc.perform(get("/admin/rows").with(anonymous())).andExpect(status().is3xxRedirection());
        mvc.perform(get(SELECTION).with(anonymous())).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin").param("page", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/admin/rows").param("pageSize", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(SELECTION).param("status", "missing")).andExpect(status().isBadRequest());
        mvc.perform(get(SELECTION).param("scope", "oops")).andExpect(status().isBadRequest());
    }
}
