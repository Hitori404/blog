package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.MarkdownExportDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.service.MarkdownTransferService;
import com.example.blog.article.vo.ArticleSummaryVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.common.exception.BusinessException;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 验证管理员文件传输的权限、原子性和 Markdown 往返保真。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class MarkdownTransferIT {
    private static final String IMPORT = "/api/admin/markdown/import";
    private static final String EXPORT = "/api/admin/markdown/export";
    private final MockMvc mvc;
    private final ObjectMapper json;
    private final ArticleService articles;
    private final CategoryService categories;
    private final MarkdownTransferService transfer;

    @Autowired
    MarkdownTransferIT(MockMvc mvc, ObjectMapper json, ArticleService articles, CategoryService categories,
                       MarkdownTransferService transfer) {
        this.mvc = mvc;
        this.json = json;
        this.articles = articles;
        this.categories = categories;
        this.transfer = transfer;
    }

    @Test
    @DisplayName("多选导入识别 BOM、一级标题和文件名，保留正文与换行，只在指定分类新建草稿")
    void createDraftsInCategory() throws Exception {
        long category = categories.createCategory(new CategoryCreateDTO("旅行", null)).id();
        String body = "# 京都\r\n\r\n  随笔  \r\n";
        mvc.perform(multipart(IMPORT).file(file("记录.MD", "\uFEFF" + body)).file(file("京都.markdown", "第二篇"))
                        .param("categoryId", Long.toString(category)).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data").value(2));
        List<ArticleSummaryVO> saved = articles.listArticles();
        assertThat(saved).hasSize(2).allSatisfy(item -> {
            assertThat(item.title()).isEqualTo("京都");
            assertThat(item.categoryId()).isEqualTo(category);
            assertThat(item.published()).isFalse();
        });
        assertThat(saved).extracting(item -> articles.getArticle(item.id()).content())
                .containsExactlyInAnyOrder(body, "第二篇");
    }

    @Test
    @DisplayName("仅导出勾选的最新草稿，同名与路径字符安全处理，解压再导入保留标题、摘要和全文")
    void roundTripSelectedDrafts() throws Exception {
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("已发布标题", "", "旧正文"));
        ArticleVO live = articles.publishArticle(draft.id(), draft.version());
        String title = "../系统\\\"笔记\":*?";
        String summary = "摘要\n\"引号\" 和 \\ 路径";
        String body = "  开头缩进\r\n---\r\n# 另一标题\n\n结尾  ";
        articles.updateArticle(live.id(), new ArticleUpdateDTO(title, summary, body, live.version()));
        ArticleVO other = articles.createArticle(new ArticleCreateDTO(title, summary, body));
        articles.createArticle(new ArticleCreateDTO("未勾选", "", "隐私"));
        MarkdownExportDTO selection = new MarkdownExportDTO(List.of(live.id(), other.id()));
        byte[] archive = mvc.perform(post(EXPORT).with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(selection)))
                .andExpect(status().isOk()).andExpect(content().contentType("application/zip"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"articles.zip\""))
                .andReturn().getResponse().getContentAsByteArray();
        MockMultipartHttpServletRequestBuilder upload = multipart(IMPORT);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (long id : selection.ids()) {
                ZipEntry entry = zip.getNextEntry();
                assertThat(entry.getName()).startsWith(id + "-").endsWith(".md")
                        .doesNotContain("..", "/", "\\", "\"", ":", "*", "?");
                upload.file(new MockMultipartFile("files", entry.getName(), "text/markdown", zip.readAllBytes()));
            }
            assertThat(zip.getNextEntry()).isNull();
        }
        mvc.perform(upload.with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data").value(2));
        assertThat(articles.listArticles()).hasSize(5).filteredOn(item -> item.id() > other.id()
                && item.title().equals(title)).hasSize(2).allSatisfy(item -> {
            assertThat(item.summary()).isEqualTo(summary);
            assertThat(articles.getArticle(item.id()).content()).isEqualTo(body);
            assertThat(item.published()).isFalse();
        });
        assertThat(articles.getPublishedArticle(live.id()).content()).isEqualTo("旧正文");
    }

    @Test
    @DisplayName("拒绝路径、坏编码、二进制、错误扩展名、过长正文和损坏的导出头，不留下部分草稿")
    void rejectInvalidFiles() throws Exception {
        for (MockMultipartFile bad : List.of(file("../路径.md", ""), file("外部.html", "x"), file("空字节.md", "\0"),
                file("大.md", "字".repeat(100_001)), file("损坏.md", "---\nbocchi: 1\ntitle: 2\n"),
                new MockMultipartFile("files", "编码.md", "text/plain", new byte[]{(byte) 0xff}),
                new MockMultipartFile("files", "超限.md", "text/plain", new byte[320 * 1024 + 1]))) {
            mvc.perform(multipart(IMPORT).file(file("有效.md", "有效")).file(bad)
                            .with(user("admin").roles("ADMIN")).with(csrf()))
                    .andExpect(status().isBadRequest());
        }
        assertThat(articles.listArticles()).isEmpty();
    }

    @Test
    @DisplayName("一次可导入 30 份文件，超出数量或没有文件时拒绝整批请求")
    void limitBatch() throws Exception {
        for (int count : List.of(0, 31, 30)) {
            MockMultipartHttpServletRequestBuilder upload = multipart(IMPORT);
            for (int index = 0; index < count; index++) {
                upload.file(file(index + ".md", "正文"));
            }
            mvc.perform(upload.with(user("admin").roles("ADMIN")).with(csrf()))
                    .andExpect(count == 30 ? status().isCreated() : status().isBadRequest());
        }
        assertThat(articles.listArticles()).hasSize(30);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("后续写入遇到已删除的分类，先前的草稿一并回滚")
    void rollBackOnWriteFailure() {
        List<ArticleCreateDTO> rows = List.of(new ArticleCreateDTO("第一篇", "", "正文"),
                new ArticleCreateDTO("第二篇", "", "正文", Long.MAX_VALUE));
        assertThatThrownBy(() -> transfer.importDrafts(rows)).isInstanceOf(BusinessException.class);
        assertThat(articles.listArticles()).isEmpty();
    }

    @Test
    @DisplayName("导出拒绝缺失、重复、小数或空标识，任一草稿已删除时不生成部分 ZIP")
    void rejectInvalidSelection() throws Exception {
        for (String ids : List.of("[]", "[1,1]", "[1.5]", "[null]", "[0]")) {
            mvc.perform(post(EXPORT).with(user("admin").roles("ADMIN")).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":" + ids + "}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(EXPORT).with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[1000]}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(2001));
    }

    @Test
    @DisplayName("批量导入和导出都要求管理员身份与防伪令牌")
    void enforceAccess() throws Exception {
        mvc.perform(multipart(IMPORT).file(file("私人.md", "正文")).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post(EXPORT).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(multipart(IMPORT).file(file("私人.md", "正文")).with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(post(EXPORT).with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
    }

    private MockMultipartFile file(String name, String text) {
        return new MockMultipartFile("files", name, "text/markdown", text.getBytes(StandardCharsets.UTF_8));
    }
}
