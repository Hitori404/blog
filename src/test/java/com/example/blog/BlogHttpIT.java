package com.example.blog;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.ArticleVersionDTO;
import com.example.blog.article.dto.PreviewDTO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.codex.dto.CodexRequestDTO;
import com.example.blog.codex.service.CodexService;
import com.example.blog.common.result.Result;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 通过真实安全过滤器、模板与 H2 交互。所有模型调用使用测试替身，测试写入随事务回滚。 */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class BlogHttpIT {
    private static final String ARTICLES = "/api/admin/articles";
    private static final String POLISH = "/api/admin/codex/polish";
    private static final String BODY = "**有序队列**\n\n<script>alert(42)</script>\n\n[危险](javascript:alert)";
    private static final String TITLE = "Java 并发随记";
    private static final String PRIVATE_TITLE = "尚未公开的修改";
    private final MockMvc mvc;
    private final ObjectMapper json;

    @MockitoBean
    private CodexService codex;

    @Autowired
    BlogHttpIT(MockMvc mvc, ObjectMapper json) {
        this.mvc = mvc;
        this.json = json;
    }

    @Test
    @DisplayName("后台页面需要管理员登录，访客可以打开登录页和博客，站点不提供注册入口")
    void restrictAdminPages() throws Exception {
        for (String path : List.of("/admin", "/admin/editor")) {
            mvc.perform(get(path)).andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrlPattern("**/admin/login"));
        }
        mvc.perform(get("/admin/login")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("action=\"/admin/login\"")))
                .andExpect(content().string(containsString("name=\"password\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(not(containsString("/register"))));
        mvc.perform(admin(get("/admin/login"))).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin"));
        mvc.perform(get("/register")).andExpect(status().isNotFound());
        mvc.perform(get("/about")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")));
        mvc.perform(get("/admin/editor").with(user("reader").roles("READER")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("访客访问空首页和关于页时不显示后台入口，网址参数不能开启管理权限")
    void hideAdminLinksFromVisitors() throws Exception {
        for (String path : List.of("/", "/about", "/?owner=true&admin=true")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("href=\"/admin"))))
                    .andExpect(content().string(not(containsString("写文章"))))
                    .andExpect(content().string(not(containsString("写第一篇文章"))));
        }
        mvc.perform(get("/admin").param("admin", "true")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/admin/login"));
    }

    @Test
    @DisplayName("管理员访问空首页、关于页和空搜索结果时看到与访客相同的页面")
    void keepPublicPagesInVisitorMode() throws Exception {
        mvc.perform(get("/").with(user("reader").roles("READER"))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/admin"))));
        for (String path : List.of("/", "/about", "/archive", "/search?q=Java", "/?owner=true&admin=true")) {
            assertVisitorView(path);
        }
        mvc.perform(admin(get("/search").param("q", "Java"))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("写第一篇文章"))))
                .andExpect(content().string(containsString("返回首页")));
    }

    @Test
    @DisplayName("管理员从后台写作和退出，公开列表与文章详情保持访客视图")
    void keepWritingInDashboard() throws Exception {
        ArticleVO article = publish(createDraft());
        for (String path : List.of("/", "/archive", "/search?q=java", "/articles/" + article.id())) {
            assertVisitorView(path);
        }
        mvc.perform(admin(get("/admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"csrf\"")))
                .andExpect(content().string(containsString("href=\"/admin/editor\"")))
                .andExpect(content().string(containsString("href=\"/admin/editor?id=" + article.id() + "\"")))
                .andExpect(content().string(containsString("action=\"/admin/logout\"")));
    }

    @Test
    @DisplayName("草稿仅对管理员可见，发布后前台显示快照，后续草稿编辑不会泄露到公开页面")
    void publishAndRenderSnapshots() throws Exception {
        ArticleVO draft = createDraft();
        String detail = "/articles/" + draft.id();
        assertThat(draft.version()).isOne();
        assertThat(draft.published()).isFalse();
        assertThat(draft.content()).isEqualTo(BODY);

        mvc.perform(admin(get("/admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString(TITLE)));
        mvc.perform(admin(get("/admin/editor"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"csrf\"")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
        mvc.perform(admin(get("/admin/editor").param("id", Long.toString(draft.id()))))
                .andExpect(status().isOk()).andExpect(content().string(containsString(TITLE)))
                .andExpect(content().string(not(containsString("<script>alert(42)</script>"))));
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString(TITLE))));
        assertHidden(detail);

        ArticleVO published = publish(draft);
        assertThat(published.published()).isTrue();
        assertThat(published.version()).isEqualTo(draft.version() + 1);
        ArticleUpdateDTO changes = new ArticleUpdateDTO(PRIVATE_TITLE, "草稿摘要", "草稿正文", published.version());
        ArticleVO edited = readArticle(write(put(ARTICLES + "/{id}", draft.id()), changes)
                .andExpect(status().isOk()));
        assertThat(edited.modified()).isTrue();
        assertThat(edited.title()).isEqualTo(PRIVATE_TITLE);

        for (String path : List.of("/", "/archive", "/search?q=java", detail)) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                    .andExpect(content().string(not(containsString("href=\"/admin"))))
                    .andExpect(content().string(not(containsString("<footer"))))
                    .andExpect(content().string(containsString(TITLE)))
                    .andExpect(content().string(not(containsString(PRIVATE_TITLE))));
        }
        mvc.perform(get("/search").param("q", "Kotlin")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString(TITLE))));
        mvc.perform(get(detail)).andExpect(status().isOk())
                .andExpect(content().string(containsString("<strong>有序队列</strong>")))
                .andExpect(content().string(not(containsString("<script>alert(42)</script>"))))
                .andExpect(content().string(not(containsString("javascript:alert"))));
    }

    @Test
    @DisplayName("首页、关于和登录页使用后藤一里原图，首页和搜索结果不展示文章封面")
    void renderCharacterWithoutPostCovers() throws Exception {
        publish(createDraft());
        for (String path : List.of("/", "/about", "/admin/login")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("<footer"))))
                    .andExpect(content().string(containsString("/images/hitori.png")));
        }
        mvc.perform(get("/images/hitori.png")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG));
        for (String path : List.of("/", "/search?q=java")) {
            String html = mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(containsString(TITLE)))
                    .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            int start = html.indexOf("class=\"post-card\"");
            assertThat(start).isNotNegative();
            assertThat(html.substring(start, html.indexOf("</a>", start))).doesNotContain("<img", "<picture");
        }
    }

    @Test
    @DisplayName("公开搜索分页保留搜索条件，标题与摘要按文本显示")
    void pageSearchResults() throws Exception {
        for (int index = 0; index < 10; index++) {
            ArticleCreateDTO article = new ArticleCreateDTO("Paging " + index + " <em>标题</em>",
                    "<script>alert(9)</script>", "分页文章");
            publish(readArticle(write(post(ARTICLES), article).andExpect(status().isCreated())));
        }

        mvc.perform(get("/search").param("q", "paging")).andExpect(status().isOk())
                .andExpect(content().string(containsString("page=2")))
                .andExpect(content().string(containsString("q=paging")))
                .andExpect(content().string(containsString("Paging 9 &lt;em&gt;标题&lt;/em&gt;")))
                .andExpect(content().string(not(containsString("<script>alert(9)</script>"))))
                .andExpect(content().string(not(containsString("Paging 0"))));
        mvc.perform(get("/").param("q", "paging").param("page", "2")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Paging 0")))
                .andExpect(content().string(not(containsString("Paging 9"))));
    }

    @Test
    @DisplayName("撤回后访客得到 HTML 404，草稿可继续编辑，删除后管理页面也无法打开它")
    void unpublishAndDelete() throws Exception {
        ArticleVO article = publish(createDraft());
        String path = ARTICLES + "/" + article.id();
        ArticleVO draft = readArticle(write(post(path + "/unpublish"), new ArticleVersionDTO(article.version()))
                .andExpect(status().isOk()));
        assertThat(draft.published()).isFalse();
        assertThat(draft.version()).isEqualTo(article.version() + 1);
        assertHidden("/articles/" + article.id());
        mvc.perform(admin(get("/admin/editor").param("id", Long.toString(draft.id()))))
                .andExpect(status().isOk()).andExpect(content().string(containsString(TITLE)));

        write(delete(path), new ArticleVersionDTO(draft.version())).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data").value(nullValue()));
        mvc.perform(admin(get("/admin/editor").param("id", Long.toString(draft.id()))))
                .andExpect(status().isNotFound());
        write(delete(path), new ArticleVersionDTO(draft.version())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(2001));
    }

    @Test
    @DisplayName("编辑旧版本返回 409 和稳定业务码，不改变公开文章")
    void rejectStaleVersion() throws Exception {
        ArticleVO draft = createDraft();
        publish(draft);
        ArticleUpdateDTO stale = new ArticleUpdateDTO("旧窗口覆盖", "", "旧正文", draft.version());
        write(put(ARTICLES + "/{id}", draft.id()), stale).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(2002)).andExpect(jsonPath("$.data").value(nullValue()));
        mvc.perform(get("/articles/{id}", draft.id())).andExpect(status().isOk())
                .andExpect(content().string(containsString(TITLE)));
    }

    @Test
    @DisplayName("错误 JSON、无效标题、缺少版本和错误媒体类型得到对应错误响应")
    void validateWrites() throws Exception {
        write(post(ARTICLES), new ArticleCreateDTO(" ", null, "正文"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.message").isNotEmpty()).andExpect(jsonPath("$.data").value(nullValue()));
        write(post(ARTICLES + "/1/publish"), new ArticleVersionDTO(null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(1001));
        mvc.perform(admin(post(ARTICLES)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(1001));
        mvc.perform(admin(post(ARTICLES)).with(csrf()).contentType(MediaType.TEXT_PLAIN).content("错误格式"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value(1006));
    }

    @Test
    @DisplayName("Markdown 预览保留格式，原始脚本被转义，危险链接失效")
    void renderSafePreview() throws Exception {
        write(post("/api/admin/preview"), new PreviewDTO(BODY)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data", containsString("<strong>有序队列</strong>")))
                .andExpect(jsonPath("$.data", containsString("&lt;script&gt;")))
                .andExpect(jsonPath("$.data", not(containsString("javascript:alert"))));
    }

    @Test
    @DisplayName("匿名、权限不足或缺少 CSRF 的用户无法写入文章、请求预览或调用 Codex")
    void rejectUnauthorizedRequests() throws Exception {
        for (String path : List.of(ARTICLES, "/api/admin/preview", POLISH)) {
            String body = "{\"title\":\"测试\",\"content\":\"受保护内容\"}";
            mvc.perform(post(path).with(anonymous()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(1002));
            mvc.perform(post(path).with(user("reader").roles("READER")).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(1003));
            mvc.perform(admin(post(path)).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(1003));
        }
        write(post(POLISH), new CodexRequestDTO("字".repeat(32_001)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(1001));
        verifyNoInteractions(codex);
    }

    @Test
    @DisplayName("管理员可获得标题、摘要和润色结果，建议不会生成文章")
    void returnSuggestionsOnly() throws Exception {
        CodexRequestDTO request = new CodexRequestDTO("待修改的文本");
        when(codex.generateTitles(request.content())).thenReturn(List.of("标题甲", "标题乙", "标题丙"));
        when(codex.generateSummary(request.content())).thenReturn("摘要建议");
        when(codex.polishContent(request.content())).thenReturn("润色建议");
        write(post("/api/admin/codex/titles"), request).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0]").value("标题甲"));
        write(post("/api/admin/codex/summary"), request).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("摘要建议"));
        write(post(POLISH), request).andExpect(status().isOk()).andExpect(jsonPath("$.data").value("润色建议"));
        mvc.perform(admin(get("/admin"))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("标题甲"))));
    }

    private ArticleVO createDraft() throws Exception {
        return readArticle(write(post(ARTICLES), new ArticleCreateDTO(TITLE, "概述", BODY))
                .andExpect(status().isCreated()));
    }

    private ArticleVO publish(ArticleVO draft) throws Exception {
        return readArticle(write(post(ARTICLES + "/{id}/publish", draft.id()), new ArticleVersionDTO(draft.version()))
                .andExpect(status().isOk()));
    }

    private ArticleVO readArticle(ResultActions response) throws Exception {
        byte[] body = response.andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").isNumber()).andReturn().getResponse().getContentAsByteArray();
        Result<ArticleVO> result = json.readValue(body, new TypeReference<Result<ArticleVO>>() { });
        return result.data();
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.with(user("admin").roles("ADMIN"));
    }

    private void assertVisitorView(String path) throws Exception {
        byte[] visitorPage = mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/admin"))))
                .andExpect(content().string(not(containsString("name=\"csrf\""))))
                .andReturn().getResponse().getContentAsByteArray();
        mvc.perform(admin(get(path))).andExpect(status().isOk())
                .andExpect(content().bytes(visitorPage));
    }

    private ResultActions write(MockHttpServletRequestBuilder request, Object payload) throws Exception {
        return mvc.perform(admin(request).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(payload)))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    private void assertHidden(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(not(containsString(TITLE))));
    }
}
