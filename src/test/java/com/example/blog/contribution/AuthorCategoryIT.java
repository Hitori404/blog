package com.example.blog.contribution;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.contribution.dto.AuthorCreateDTO;
import com.example.blog.contribution.dto.PublishDTO;
import com.example.blog.contribution.service.AuthorService;
import com.example.blog.contribution.service.SubmissionService;
import com.example.blog.support.PostgresTestDatabase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 用真实作者令牌和独立的 PostgreSQL 验证分类权限和审核边界。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never", "blog.name=投稿分类测试"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class AuthorCategoryIT {
    private static final String CATEGORIES = "/api/author/categories";
    private static final String DRAFTS = "/api/author/submissions";
    private final MockMvc mvc;
    private final ObjectMapper json;
    private final AuthorService authors;
    private final CategoryService categories;
    private final SubmissionService submissions;
    private final ArticleService articles;
    private String token;

    @Autowired
    AuthorCategoryIT(MockMvc mvc, ObjectMapper json, AuthorService authors, CategoryService categories,
                     SubmissionService submissions, ArticleService articles) {
        this.mvc = mvc;
        this.json = json;
        this.authors = authors;
        this.categories = categories;
        this.submissions = submissions;
        this.articles = articles;
    }

    @BeforeEach
    void prepareAccount() {
        token = account("codex");
    }

    @Test
    @DisplayName("送审时复用或创建私有子分类，审核可改选，发布后换分类和删除均保留原文和快照")
    void manageOwnArticle() throws Exception {
        long root = create("codex", null);
        long id = draft(token);
        String submit = "{\"version\":1,\"categoryName\":\"  并发  \"}";
        long suggested = data(call(post(DRAFTS + "/" + id + "/submit"), token, submit)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.categoryId").isNumber()))
                .get("categoryId").asLong();
        mvc.perform(get("/admin/reviews/" + id).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString(
                        "data-category=\"" + suggested + "\"")));
        long second = draft(token);
        call(post(DRAFTS + "/" + second + "/submit"), token, submit)
                .andExpect(jsonPath("$.data.categoryId").value(suggested));
        call(get(CATEGORIES), token, "").andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].parentId").value(root))
                .andExpect(jsonPath("$.data[0].visible").value(false));
        long other = data(call(post(CATEGORIES), token, "{\"name\":\"调度\",\"visible\":true,\"parentId\":9}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.parentId").value(root))
                .andExpect(jsonPath("$.data.visible").value(false))).get("id").asLong();
        long article = submissions.publish(id, new PublishDTO(2L, other)).articleId();
        ArticleVO before = articles.getArticle(article);
        assertThat(before.categoryId()).isEqualTo(other);
        assertThat(before.categoryHidden()).isTrue();
        mvc.perform(get("/articles/" + article)).andExpect(status().isNotFound());
        mvc.perform(get("/articles/" + article).with(user(authors.loadAuthor("codex"))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("原文")));
        call(get(DRAFTS + "/" + id), token, "").andExpect(jsonPath("$.data.visible").value(false))
                .andExpect(jsonPath("$.data.privateArticle").value(true));
        String path = DRAFTS + "/" + id + "/category";
        String move = "{\"previousId\":" + other + ",\"targetId\":" + suggested + "}";
        call(put(path), token, move).andExpect(status().isOk());
        assertThat(articles.getArticle(article).categoryId()).isEqualTo(suggested);
        call(put(path), token, move).andExpect(status().isConflict());
        String category = CATEGORIES + "/" + suggested;
        call(put(category), token, "{\"name\":\"并发编程\",\"version\":1,\"parentId\":null,\"visible\":true}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("并发编程"))
                .andExpect(jsonPath("$.data.parentId").value(root)).andExpect(jsonPath("$.data.visible").value(false));
        call(delete(category + "?version=1"), token, "").andExpect(status().isConflict());
        call(delete(category + "?version=2"), token, "").andExpect(status().isOk());
        assertThat(articles.getArticle(article).categoryId()).isNull();
        assertThat(articles.getArticle(article).version()).isEqualTo(before.version());
        assertThat(articles.getArticle(article).privateArticle()).isTrue();
        mvc.perform(get("/articles/" + article)).andExpect(status().isNotFound());
        mvc.perform(get("/articles/" + article).with(user(authors.loadAuthor("codex"))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("原文")));
        call(get(DRAFTS + "/" + second), token, "").andExpect(jsonPath("$.data.categoryId").doesNotExist());
    }

    @Test
    @DisplayName("缺少授权顶层分类时拒绝写入，不使用其他目录的同名节点")
    void missingRoot() throws Exception {
        create("codex", create("其他", null));
        call(post(CATEGORIES), token, "{\"name\":\"测试\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4008));
        call(get(CATEGORIES), token, "").andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DirtiesContext
    @DisplayName("错误版本送审不遗留分类，并发送审同名子分类只创建一次")
    void concurrentSubmit() throws Exception {
        create("codex", null);
        long first = draft(token);
        long second = draft(token);
        call(post(DRAFTS + "/" + first + "/submit"), token, "{\"version\":2,\"categoryName\":\"不应保留\"}")
                .andExpect(status().isConflict());
        call(get(CATEGORIES), token, "").andExpect(jsonPath("$.data").isEmpty());
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Long> left = executor.submit(() -> submitTogether(first, start));
            Future<Long> right = executor.submit(() -> submitTogether(second, start));
            assertThat(left.get(15, TimeUnit.SECONDS)).isEqualTo(right.get(15, TimeUnit.SECONDS));
        }
        call(get(CATEGORIES), token, "").andExpect(jsonPath("$.data.length()").value(1));
    }

    private long submitTogether(long id, CyclicBarrier start) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        return data(call(post(DRAFTS + "/" + id + "/submit"), token, "{\"version\":1,\"categoryName\":\"并发\"}")
                .andExpect(status().isOk())).get("categoryId").asLong();
    }

    @Test
    @DisplayName("后台新建重名子分类时报告冲突")
    void duplicateCategory() throws Exception {
        create("并发", create("codex", null));
        call(post(CATEGORIES), token, "{\"name\":\"并发\"}").andExpect(status().isConflict());
    }

    @Test
    @DisplayName("同署名作者无权限，顶层、孙分类、其他分支和他人文章均不可操作")
    void isolateCategories() throws Exception {
        String writer = account("writer");
        long root = create("codex", null);
        long child = create("并发", root);
        long nested = create("细节", child);
        long outside = create("其他", null);
        long otherChild = create("codex", outside);
        call(get(CATEGORIES), token, "").andExpect(jsonPath("$.data.length()").value(1));
        call(get(CATEGORIES), writer, "").andExpect(status().isForbidden());
        call(post(CATEGORIES), writer, "{\"name\":\"新增\"}").andExpect(status().isForbidden());
        call(post(CATEGORIES), token, "{\"name\":\"　\"}").andExpect(status().isBadRequest());
        call(post(CATEGORIES), token, "{\"name\":\"其他/越界\"}").andExpect(status().isBadRequest());
        String rename = "{\"name\":\"改名\",\"version\":1}";
        call(put(CATEGORIES + "/" + child), writer, rename).andExpect(status().isForbidden());
        call(delete(CATEGORIES + "/" + child + "?version=1"), writer, "").andExpect(status().isForbidden());
        for (long id : new long[]{root, nested, outside, otherChild}) {
            call(put(CATEGORIES + "/" + id), token, rename).andExpect(status().isNotFound());
            call(delete(CATEGORIES + "/" + id + "?version=1"), token, "").andExpect(status().isNotFound());
        }
        call(delete(CATEGORIES + "/" + child + "?version=1"), token, "").andExpect(status().isConflict());
        long foreign = draft(writer);
        String send = DRAFTS + "/" + foreign + "/submit";
        call(post(send), writer, "{\"version\":1,\"categoryName\":\"越界\"}").andExpect(status().isForbidden());
        call(post(send), writer, "{\"version\":1}").andExpect(status().isOk());
        long article = submissions.publish(foreign, new PublishDTO(2L, outside)).articleId();
        String move = "{\"previousId\":" + outside + ",\"targetId\":" + child + "}";
        call(put(DRAFTS + "/" + foreign + "/category"), token, move).andExpect(status().isNotFound());
        assertThat(articles.getArticle(article).categoryId()).isEqualTo(outside);
        long own = draft(token);
        call(post(DRAFTS + "/" + own + "/submit"), token, "{\"version\":1}").andExpect(status().isOk());
        submissions.publish(own, new PublishDTO(2L, null));
        call(put(DRAFTS + "/" + own + "/category"), token,
                "{\"previousId\":null,\"targetId\":" + outside + "}").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("其他作者已撤回的文章及管理员草稿也能阻止删除所属分类")
    void protectOthers() throws Exception {
        long root = create("codex", null);
        long shared = create("共享", root);
        long admin = create("管理员", root);
        String writer = account("other");
        long id = draft(writer);
        call(post(DRAFTS + "/" + id + "/submit"), writer, "{\"version\":1}").andExpect(status().isOk());
        long article = submissions.publish(id, new PublishDTO(2L, shared)).articleId();
        articles.unpublishArticle(article, 2);
        long draft = articles.createArticle(new ArticleCreateDTO("未发布", "", "", admin)).id();
        for (long target : new long[]{shared, admin}) {
            call(delete(CATEGORIES + "/" + target + "?version=1"), token, "").andExpect(status().isConflict());
        }
        assertThat(articles.getArticle(article).categoryId()).isEqualTo(shared);
        assertThat(articles.getArticle(draft).categoryId()).isEqualTo(admin);
    }

    private String account(String username) {
        authors.createAuthor(new AuthorCreateDTO(username, "Codex", UUID.randomUUID().toString()));
        return authors.issueToken(username).token();
    }

    private long create(String name, Long parentId) {
        return categories.createCategory(new CategoryCreateDTO(name, parentId)).id();
    }

    private long draft(String bearer) throws Exception {
        return data(call(post(DRAFTS), bearer, "{\"title\":\"分类测试\",\"content\":\"原文\"}")
                .andExpect(status().isCreated())).get("id").asLong();
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String bearer, String body) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode data(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsByteArray()).get("data");
    }
}
