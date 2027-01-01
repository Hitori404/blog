package com.example.blog.contribution;

import com.example.blog.contribution.dto.PublishDTO;
import com.example.blog.contribution.service.SubmissionService;
import com.example.blog.contribution.vo.SubmissionVO;
import com.example.blog.support.PostgresTestDatabase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 在临时 PostgreSQL 和真实安全过滤器上验证多作者投稿边界，不使用真实令牌。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ContributionIT {
    private static final String AUTHORS = "/api/admin/authors";
    private static final String DRAFTS = "/api/author/submissions";
    private static final String REVIEWS = "/api/admin/reviews/";
    private static final String TEXT = """
            {"title":"可见性与原子性","summary":"一份投稿","content":"**示例**<script>bad()</script>"}
            """;
    private final MockMvc mvc;
    private final ObjectMapper json;
    private final SubmissionService submissions;
    private final TransactionTemplate transactions;

    @Autowired
    ContributionIT(MockMvc mvc, ObjectMapper json, SubmissionService submissions, TransactionTemplate transactions) {
        this.mvc = mvc;
        this.json = json;
        this.submissions = submissions;
        this.transactions = transactions;
    }

    @Test
    @DisplayName("作者登录仅能写自己的稿件，跨账号访问隐藏存在性，禁用后旧会话和令牌均失效")
    void isolateAuthors() throws Exception {
        String password = UUID.randomUUID().toString();
        String token = createAuthor("alice", password);
        String other = createAuthor("bob", password);
        MockHttpSession session = (MockHttpSession) mvc.perform(post("/admin/login").with(csrf())
                        .param("username", "alice").param("password", password))
                .andExpect(redirectedUrl("/author")).andReturn().getRequest().getSession(false);
        assertThat(session).isNotNull();
        mvc.perform(get("/author").session(session)).andExpect(status().isOk());
        mvc.perform(get("/author/editor").session(session)).andExpect(status().isOk());
        mvc.perform(get("/author")).andExpect(status().is3xxRedirection());
        mvc.perform(get(DRAFTS).session(session).header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/admin").session(session)).andExpect(status().isForbidden());
        mvc.perform(post(DRAFTS).session(session).contentType(MediaType.APPLICATION_JSON).content(TEXT))
                .andExpect(status().isForbidden());
        JsonNode draft = data(mvc.perform(post(DRAFTS).session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(TEXT)).andExpect(status().isCreated()));
        String url = DRAFTS + "/" + draft.get("id").asLong();
        bearer(get(url), token, "").andExpect(status().isOk());
        bearer(get(url), other, "").andExpect(status().isNotFound());
        bearer(get(DRAFTS), other, "").andExpect(jsonPath("$.data").isEmpty());
        bearer(put(url), other, change(1)).andExpect(status().isNotFound());
        bearer(post(url + "/submit"), other, version(1)).andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/articles/1/publish").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(version(1))).andExpect(status().isForbidden());
        mvc.perform(post(AUTHORS).session(session).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post(REVIEWS + "1/publish").session(session).with(csrf())).andExpect(status().isForbidden());
        admin(put(AUTHORS + "/alice/enabled"), "{\"enabled\":0}").andExpect(status().isBadRequest());
        admin(put(AUTHORS + "/alice/enabled"), "{\"enabled\":false}").andExpect(status().isOk());
        mvc.perform(get(DRAFTS).session(session)).andExpect(status().isUnauthorized());
        bearer(get(DRAFTS), token, "").andExpect(status().isUnauthorized());
        admin(put(AUTHORS + "/alice/enabled"), "{\"enabled\":true}").andExpect(status().isOk());
        bearer(get(DRAFTS), token, "").andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("定时投稿只能送审，退回后可修改再投，管理员按所见版本发布且仅发布一次")
    void review() throws Exception {
        String token = createAuthor("codex", UUID.randomUUID().toString());
        JsonNode draft = data(bearer(post(DRAFTS).header("Idempotency-Key", "daily-1"), token, TEXT)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("DRAFT")));
        long id = draft.get("id").asLong();
        bearer(post(DRAFTS).header("Idempotency-Key", "daily-1"), token, TEXT)
                .andExpect(jsonPath("$.data.id").value(id));
        bearer(post(DRAFTS).header("Idempotency-Key", "daily-1"), token, "{\"title\":\"不相同\"}")
                .andExpect(status().isConflict());
        String url = DRAFTS + "/" + id;
        bearer(post(url + "/submit"), token, version(1)).andExpect(jsonPath("$.data.status").value("PENDING"));
        bearer(put(url), token, change(2)).andExpect(status().isConflict());
        bearer(post(REVIEWS + id + "/publish").with(csrf()), token, version(2)).andExpect(status().isUnauthorized());
        mvc.perform(get("/")).andExpect(content().string(not(containsString("可见性与原子性"))));
        admin(get("/admin/reviews"), "").andExpect(status().isOk())
                .andExpect(content().string(containsString("可见性与原子性")));
        admin(get("/admin/reviews/" + id), "").andExpect(status().isOk())
                .andExpect(content().string(containsString("<strong>示例</strong>")))
                .andExpect(content().string(not(containsString("<script>bad()"))));
        admin(post(REVIEWS + id + "/return"), "{\"version\":2,\"reason\":\"请补充测试\"}")
                .andExpect(jsonPath("$.data.status").value("RETURNED"));
        bearer(get(url), token, "").andExpect(jsonPath("$.data.reason").value("请补充测试"));
        bearer(put(url), token, change(3)).andExpect(status().isOk());
        bearer(post(url + "/submit"), token, version(4)).andExpect(status().isOk());
        admin(post(REVIEWS + id + "/publish"), version(2)).andExpect(status().isConflict());
        admin(post(REVIEWS + id + "/publish"), "{\"version\":5.4}").andExpect(status().isBadRequest());
        JsonNode approved = data(admin(post(REVIEWS + id + "/publish"), version(5))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PUBLISHED")));
        admin(post(REVIEWS + id + "/publish"), version(5)).andExpect(status().isConflict());
        bearer(put(url), token, change(6)).andExpect(status().isConflict());
        String publicPath = "/articles/" + approved.get("articleId").asLong();
        for (String path : new String[]{"/", publicPath}) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("补充测试后的稿件")))
                    .andExpect(content().string(containsString("作者-codex")))
                    .andExpect(content().string(not(containsString("请补充测试"))));
        }
        String article = "/api/admin/articles/" + approved.get("articleId").asLong();
        admin(post(article + "/unpublish"), version(2)).andExpect(status().isOk());
        bearer(get(url), token, "").andExpect(jsonPath("$.data.visible").value(false));
        mvc.perform(get(publicPath)).andExpect(status().isNotFound());
        admin(delete(article), version(3)).andExpect(status().isOk());
        bearer(get(url), token, "").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("私密投稿仅管理员和登录中的原作者可读，其他作者、令牌和已失效会话均不能访问")
    void restrictPrivatePublication() throws Exception {
        String password = UUID.randomUUID().toString();
        String token = createAuthor("owner", password);
        createAuthor("outsider", password);
        MockHttpSession owner = login("owner", password);
        MockHttpSession other = login("outsider", password);
        long id = data(bearer(post(DRAFTS), token, TEXT)).get("id").asLong();
        bearer(post(DRAFTS + "/" + id + "/submit"), token, version(1)).andExpect(status().isOk());
        JsonNode result = data(admin(post(REVIEWS + id + "/publish"), """
                {"version":2,"privateArticle":true}
                """).andExpect(status().isOk()));
        String path = "/articles/" + result.get("articleId").asLong();
        mvc.perform(get(path)).andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("可见性与原子性"))));
        mvc.perform(get(path).session(other)).andExpect(status().isNotFound());
        bearer(get(path), token, "").andExpect(status().isNotFound());
        mvc.perform(get("/author").session(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("私密文章")))
                .andExpect(content().string(containsString("href=\"" + path + "\"")));
        bearer(get(DRAFTS + "/" + id), token, "").andExpect(jsonPath("$.data.visible").value(false))
                .andExpect(jsonPath("$.data.privateArticle").value(true));
        mvc.perform(get(path).session(owner)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(containsString("作者-owner")))
                .andExpect(content().string(containsString("<strong>示例</strong>")))
                .andExpect(content().string(not(containsString("rel=\"canonical\""))));
        admin(get(path), "").andExpect(status().isOk()).andExpect(content().string(containsString("私密")));
        mvc.perform(put("/api/admin" + path + "/privacy").session(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":2,\"privateArticle\":false}"))
                .andExpect(status().isForbidden());
        admin(put(AUTHORS + "/owner/enabled"), "{\"enabled\":false}").andExpect(status().isOk());
        mvc.perform(get(path).session(owner)).andExpect(status().isNotFound());
        admin(put(AUTHORS + "/owner/enabled"), "{\"enabled\":true}").andExpect(status().isOk());
        mvc.perform(get(path).session(owner)).andExpect(status().isNotFound());
        mvc.perform(get(path).session(login("owner", password))).andExpect(status().isOk());
    }

    private MockHttpSession login(String username, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/admin/login").with(csrf())
                        .param("username", username).param("password", password))
                .andExpect(redirectedUrl("/author")).andReturn().getRequest().getSession(false);
    }

    @Test
    @DisplayName("审核预览加载图表组件并保留 Mermaid 围栏原文")
    void reviewDiagram() throws Exception {
        String token = createAuthor("diagram", UUID.randomUUID().toString());
        String body = """
                {"title":"流程图","content":"```mermaid\\nflowchart TD\\nA --> B\\n```"}
                """;
        long id = data(bearer(post(DRAFTS), token, body).andExpect(status().isCreated())).get("id").asLong();
        bearer(post(DRAFTS + "/" + id + "/submit"), token, version(1)).andExpect(status().isOk());
        admin(get("/admin/reviews/" + id), "").andExpect(status().isOk())
                .andExpect(content().string(containsString("<pre>```mermaid")))
                .andExpect(content().string(containsString("<code class=\"language-mermaid\">flowchart TD")))
                .andExpect(content().string(containsString("href=\"/code.css\"")))
                .andExpect(content().string(containsString("type=\"module\" src=\"/review.js\"")));
    }

    @Test
    @DisplayName("审核事务回滚保留原待审版本，两次并发通过只能成功一次")
    void atomicReview() throws Exception {
        String token = createAuthor("parallel", UUID.randomUUID().toString());
        long id = data(bearer(post(DRAFTS), token, "{\"title\":\"并发审核\",\"content\":\"正文\"}"))
                .get("id").asLong();
        String path = REVIEWS + id + "/publish";
        admin(post(path), version(1)).andExpect(status().isConflict());
        bearer(post(DRAFTS + "/" + id + "/submit"), token, version(1)).andExpect(status().isOk());
        admin(post(path), "{\"version\":2,\"categoryId\":999999}").andExpect(status().isNotFound());
        SubmissionVO rolledBack = transactions.execute(transaction -> {
            SubmissionVO result = submissions.publish(id, new PublishDTO(2L, null));
            transaction.setRollbackOnly();
            return result;
        });
        assertThat(rolledBack).isNotNull();
        mvc.perform(get("/articles/" + rolledBack.articleId())).andExpect(status().isNotFound());
        assertThat(submissions.getPending(id).version()).isEqualTo(2);

        CyclicBarrier start = new CyclicBarrier(2);
        Callable<Integer> approve = () -> {
            start.await(10, TimeUnit.SECONDS);
            return admin(post(path), version(2)).andReturn().getResponse().getStatus();
        };
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> left = pool.submit(approve);
            Future<Integer> right = pool.submit(approve);
            assertThat(List.of(left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        bearer(get(DRAFTS + "/" + id), token, "").andExpect(jsonPath("$.data.visible").value(true));
    }

    @Test
    @DisplayName("空稿可以保存，伪造的作者和审核状态不会生效，无正文不得送审")
    void validateDraft() throws Exception {
        String token = createAuthor("draft", UUID.randomUUID().toString());
        bearer(post(DRAFTS), token, "{\"title\":\"　\"}").andExpect(status().isBadRequest());
        String body = """
                {"title":"空稿测试","username":"admin","status":"PUBLISHED","articleId":12,"version":7}
                """;
        long id = data(bearer(post(DRAFTS), token, body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.username").value("draft"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))).get("id").asLong();
        bearer(post(DRAFTS + "/" + id + "/submit"), token, version(1)).andExpect(status().isBadRequest());
        admin(get("/admin/reviews/" + id), "").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("管理员名不可注册，令牌轮换和撤销立即生效，令牌不随列表返回")
    void tokenLifecycle() throws Exception {
        String password = UUID.randomUUID().toString();
        admin(post(AUTHORS), registration("admin", password)).andExpect(status().isBadRequest());
        String old = createAuthor("writer", password);
        admin(post(AUTHORS), registration("writer", password)).andExpect(status().isConflict());
        admin(get("/admin/authors"), "").andExpect(status().isOk())
                .andExpect(content().string(not(containsString(old))))
                .andExpect(content().string(not(containsString(password))));
        String current = issue("writer");
        bearer(get(DRAFTS), old, "").andExpect(status().isUnauthorized());
        bearer(get(DRAFTS), current, "").andExpect(status().isOk());
        admin(delete(AUTHORS + "/writer/token"), "").andExpect(status().isOk());
        bearer(get(DRAFTS), current, "").andExpect(status().isUnauthorized());
    }

    private String createAuthor(String username, String password) throws Exception {
        admin(post(AUTHORS), registration(username, password)).andExpect(status().isCreated());
        return issue(username);
    }

    private String registration(String username, String password) {
        return """
                {"username":"%s","displayName":"作者-%s","password":"%s"}
                """.formatted(username, username, password);
    }

    private String issue(String username) throws Exception {
        return data(admin(post(AUTHORS + "/" + username + "/token"), "")
                .andExpect(status().isOk())).get("token").asText();
    }

    private String version(long version) {
        return "{\"version\":" + version + "}";
    }

    private String change(long version) {
        return """
                {"version":%d,"title":"补充测试后的稿件","content":"已补充","summary":"新摘要"}
                """.formatted(version);
    }

    private ResultActions admin(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions bearer(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode data(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsByteArray()).get("data");
    }
}
