package com.example.blog.contribution;

import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.contribution.dto.AuthorCreateDTO;
import com.example.blog.contribution.dto.SubmissionCreateDTO;
import com.example.blog.contribution.dto.SubmissionSubmitDTO;
import com.example.blog.contribution.service.AuthorService;
import com.example.blog.contribution.service.SubmissionService;
import com.example.blog.contribution.vo.SubmissionVO;
import com.example.blog.support.PostgresTestDatabase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 使用独立 PostgreSQL 和真实提交边界，验证批量处理不会留下部分发布或部分删除的结果。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never", "blog.name=批量审核测试"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ReviewBatchIT {
    private static final String BATCH = "/api/admin/reviews/batch";
    private static final String PUBLISH = BATCH + "/publish";
    private static final String AUTHOR = "reviewer_test";
    private final MockMvc mvc;
    private final SubmissionService submissions;
    private final ArticleService articles;

    @Autowired
    ReviewBatchIT(MockMvc mvc, SubmissionService submissions, ArticleService articles) {
        this.mvc = mvc;
        this.submissions = submissions;
        this.articles = articles;
    }

    @BeforeAll
    static void createAuthor(@Autowired AuthorService authors) {
        authors.createAuthor(new AuthorCreateDTO(AUTHOR, "测试投稿人", UUID.randomUUID().toString()));
    }

    @Test
    @DisplayName("管理员可在审核列表勾选待审版本，作者查看本人的投稿时没有批量审核和删除入口")
    void showReviewControlsOnlyToAdmin(@Autowired AuthorService authors) throws Exception {
        long id = pending("列表中的原稿");
        mvc.perform(get("/admin/reviews").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"review-all\"")))
                .andExpect(content().string(containsString("data-id=\"" + id + "\" data-version=\"2\"")))
                .andExpect(content().string(containsString("id=\"batch-publish\"")))
                .andExpect(content().string(containsString("id=\"batch-delete\"")));
        mvc.perform(get("/author").with(user(authors.loadAuthor(AUTHOR)))).andExpect(status().isOk())
                .andExpect(content().string(containsString("列表中的原稿")))
                .andExpect(content().string(not(containsString("id=\"batch-publish\""))))
                .andExpect(content().string(not(containsString("id=\"batch-delete\""))));
    }

    @Test
    @DisplayName("按选择顺序逐篇应用分类并发布，重复批准和删除已发布原稿均返回冲突")
    void publishInOrder(@Autowired CategoryService categories) throws Exception {
        long category = categories.createCategory(new CategoryCreateDTO("批量归档", null, true)).id();
        long last = pending("后发布");
        long first = pending("先发布");
        String body = batch(item(first, 2, category), item(last, 2, null));
        admin(post(PUBLISH), body).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));

        long firstArticle = submissions.getOwn(AUTHOR, first).articleId();
        long lastArticle = submissions.getOwn(AUTHOR, last).articleId();
        assertThat(firstArticle).isLessThan(lastArticle);
        assertThat(articles.getArticle(firstArticle).categoryId()).isEqualTo(category);
        assertThat(articles.getPublishedArticle(firstArticle).title()).isEqualTo("先发布");
        assertThat(articles.getArticle(lastArticle).categoryId()).isNull();
        assertThat(articles.getPublishedArticle(lastArticle).title()).isEqualTo("后发布");
        admin(post(PUBLISH), body).andExpect(status().isConflict());
        admin(delete(BATCH), batch(selection(first, 3))).andExpect(status().isConflict());
        assertThat(submissions.getOwn(AUTHOR, first).visible()).isTrue();
    }

    @Test
    @DisplayName("批量审核逐篇选择私密或公开，未指定时沿用公开发布")
    void publishWithDifferentVisibility() throws Exception {
        long first = pending("私密投稿");
        long second = pending("公开投稿");
        String privateItem = """
                {"id":%d,"version":2,"categoryId":null,"privateArticle":true}
                """.formatted(first);
        admin(post(PUBLISH), batch(privateItem, item(second, 2, null))).andExpect(status().isOk());
        mvc.perform(get("/articles/" + submissions.getOwn(AUTHOR, first).articleId())).andExpect(status().isNotFound());
        mvc.perform(get("/articles/" + submissions.getOwn(AUTHOR, second).articleId())).andExpect(status().isOk());
    }

    @Test
    @DisplayName("过期版本或分类已失效时不生成文章，混入草稿或过期稿时撤销整批删除")
    void rejectConflicts() throws Exception {
        long first = pending("保留第一篇");
        long second = pending("保留第二篇");
        long draft = draft("私有草稿").id();
        int before = articles.listArticles().size();
        admin(post(PUBLISH), batch(item(first, 2, null), item(second, 1, null)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(4004));
        admin(post(PUBLISH), batch(item(first, 2, null), item(second, 2, Long.MAX_VALUE)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(2006));
        assertThat(articles.listArticles()).hasSize(before);
        admin(delete(BATCH), batch(selection(first, 2), selection(draft, 1))).andExpect(status().isConflict());
        admin(delete(BATCH), batch(selection(first, 2), selection(second, 1))).andExpect(status().isConflict());
        assertThat(submissions.getPending(first).version()).isEqualTo(2);
        assertThat(submissions.getPending(second).version()).isEqualTo(2);

        String body = batch(selection(first, 2), selection(second, 2));
        admin(delete(BATCH), body).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
        admin(delete(BATCH), body).andExpect(status().isConflict());
        assertThat(submissions.listOwn(AUTHOR, 1)).extracting(SubmissionVO::id)
                .contains(draft).doesNotContain(first, second);
    }

    @Test
    @DisplayName("批量审核仅允许带防伪令牌的管理员，拒绝空项、重复标识、非法数字和超过一页的请求")
    void validateBatch() throws Exception {
        long id = pending("输入校验");
        String valid = item(id, 2, null);
        String tooMany = IntStream.rangeClosed(1, 31).mapToObj(i -> item(i, 2, null))
                .collect(Collectors.joining(","));
        for (boolean publishing : List.of(true, false)) {
            MockHttpServletRequestBuilder request = publishing ? post(PUBLISH) : delete(BATCH);
            mvc.perform(request.with(user("writer").roles("AUTHOR")).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(batch(valid))).andExpect(status().isForbidden());
            mvc.perform((publishing ? post(PUBLISH) : delete(BATCH)).with(user("admin").roles("ADMIN"))
                    .contentType(MediaType.APPLICATION_JSON).content(batch(valid))).andExpect(status().isForbidden());
            for (String body : List.of(batch(), batch("null"), batch(valid, valid), batch(item(id, 0, null)),
                    batch("{\"id\":1.5,\"version\":2,\"categoryId\":null}"), batch(tooMany))) {
                admin(publishing ? post(PUBLISH) : delete(BATCH), body).andExpect(status().isBadRequest());
            }
        }
        admin(post(PUBLISH), batch(item(id, 2, -1L))).andExpect(status().isBadRequest());
        assertThat(submissions.getPending(id).version()).isEqualTo(2);
    }

    @Test
    @DisplayName("逆序并发通过与删除同一批时仅一方成功，两份原稿的结果一致")
    void concurrentReview() throws Exception {
        long first = pending("并发一");
        long second = pending("并发二");
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> publish = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return admin(post(PUBLISH), batch(item(first, 2, null), item(second, 2, null)))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> remove = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return admin(delete(BATCH), batch(selection(second, 2), selection(first, 2)))
                        .andReturn().getResponse().getStatus();
            });
            int status = publish.get(15, TimeUnit.SECONDS);
            assertThat(List.of(status, remove.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
            List<SubmissionVO> remaining = submissions.listOwn(AUTHOR, 1).stream()
                    .filter(row -> row.id() == first || row.id() == second).toList();
            assertThat(remaining).hasSize(status == 200 ? 2 : 0).allMatch(SubmissionVO::visible);
        }
    }

    private SubmissionVO draft(String title) {
        return submissions.create(AUTHOR, new SubmissionCreateDTO(title, "摘要", "正文"), null);
    }

    private long pending(String title) {
        SubmissionVO draft = draft(title);
        return submissions.submit(AUTHOR, draft.id(), new SubmissionSubmitDTO(draft.version(), null)).id();
    }

    private String batch(String... items) {
        return "{\"items\":[" + String.join(",", items) + "]}";
    }

    private String selection(long id, long version) {
        return "{\"id\":%d,\"version\":%d}".formatted(id, version);
    }

    private String item(long id, long version, Long category) {
        return "{\"id\":%d,\"version\":%d,\"categoryId\":%s}".formatted(id, version, category);
    }

    private ResultActions admin(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
