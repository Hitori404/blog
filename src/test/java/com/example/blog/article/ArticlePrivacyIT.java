package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

/** 在独立数据库中真实提交可见性变更，覆盖公开查询、缓存和后台版本冲突。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never", "blog.name=私密测试"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ArticlePrivacyIT {
    private final MockMvc mvc;
    private final ArticleService articles;

    @Autowired
    ArticlePrivacyIT(MockMvc mvc, ArticleService articles) {
        this.mvc = mvc;
        this.articles = articles;
    }

    @Test
    @DisplayName("公开转私密立即移除列表、分类、相邻文章、双链和站点地图，恢复公开只展示原快照")
    void hideCachedPublication(@Autowired CategoryService categories) throws Exception {
        long category = categories.createCategory(new CategoryCreateDTO("仅含一篇的分类", null, true)).id();
        ArticleVO source = articles.createArticle(new ArticleCreateDTO("入口文章", "", "[[独家笔记|相关内容]]"));
        articles.publishArticle(source.id(), source.version());
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("独家笔记", "独家摘要", "[[入口文章]]", category));
        ArticleVO live = articles.publishArticle(draft.id(), draft.version());
        String detail = "/articles/" + live.id();
        String other = "/articles/" + source.id();
        mvc.perform(get("/")).andExpect(content().string(containsString("独家笔记")));
        mvc.perform(get(other)).andExpect(content().string(containsString("独家摘要")));
        mvc.perform(get(detail)).andExpect(status().isOk());
        ArticleVO edit = articles.updateArticle(live.id(), new ArticleUpdateDTO("尚未发布", "", "保留草稿", 2L));
        privacy(edit.id(), edit.version(), true).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(4)).andExpect(jsonPath("$.data.modified").value(true));
        privacy(edit.id(), edit.version(), false).andExpect(status().isConflict());
        for (String path : List.of("/", "/search?q=独家", "/archive", "/categories", other, "/sitemap.xml")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("独家笔记"))))
                    .andExpect(content().string(not(containsString("独家摘要"))))
                    .andExpect(content().string(not(containsString("仅含一篇的分类"))))
                    .andExpect(content().string(not(containsString(detail))));
        }
        mvc.perform(get("/categories/" + category)).andExpect(status().isNotFound());
        mvc.perform(get(detail)).andExpect(status().isNotFound());
        mvc.perform(get(detail).with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("独家笔记")))
                .andExpect(content().string(containsString("class=\"wiki-link\"")))
                .andExpect(content().string(not(containsString("保留草稿"))));
        mvc.perform(get(other)).andExpect(content().string(not(containsString("独家笔记"))));
        mvc.perform(get("/admin?status=private").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("尚未发布")))
                .andExpect(content().string(not(containsString("入口文章"))));
        privacy(edit.id(), 4, false).andExpect(status().isOk());
        mvc.perform(get(other)).andExpect(content().string(containsString("独家摘要")));
        mvc.perform(get(detail)).andExpect(status().isOk()).andExpect(content().string(containsString("独家笔记")))
                .andExpect(content().string(not(containsString("保留草稿"))));
        assertThat(articles.getArticle(edit.id()).publishedAt()).isEqualTo(live.publishedAt());
    }

    @Test
    @DisplayName("管理员新稿从首次发布起私密，撤回再发布仍私密，切换范围不制造未发布修改")
    void keepPrivacyAcrossPublications(@Autowired ObjectMapper json) throws Exception {
        byte[] response = mvc.perform(post("/api/admin/articles").with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"title":"个人手记","content":"私密正文","privateArticle":true}
                        """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        long id = json.readTree(response).path("data").required("id").asLong();
        String path = "/articles/" + id;
        articles.publishArticle(id, 1);
        mvc.perform(get(path)).andExpect(status().isNotFound());
        mvc.perform(get(path).with(user("other").roles("AUTHOR"))).andExpect(status().isNotFound());
        articles.unpublishArticle(id, 2);
        mvc.perform(get(path).with(user("admin").roles("ADMIN"))).andExpect(status().isNotFound());
        articles.publishArticle(id, 3);
        mvc.perform(get(path)).andExpect(status().isNotFound());
        mvc.perform(put("/api/admin" + path + "/privacy").with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":4,\"privateArticle\":0}"))
                .andExpect(status().isBadRequest());
        privacy(id, 4, false).andExpect(status().isOk()).andExpect(jsonPath("$.data.modified").value(false));
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().string(containsString("私密正文")));
    }

    @Test
    @DisplayName("上级关闭后缓存立即失效，重新公开只恢复继承可见性的文章，批量移出与移动分支均保留私密")
    void retainPrivacyAfterLeavingHiddenBranch(@Autowired CategoryService categories) throws Exception {
        long root = categories.createCategory(new CategoryCreateDTO("工作", null, true)).id();
        long child = categories.createCategory(new CategoryCreateDTO("进行中", root, true)).id();
        long leaf = categories.createCategory(new CategoryCreateDTO("底稿", child, true)).id();
        long target = categories.createCategory(new CategoryCreateDTO("对外", null, true)).id();
        ArticleVO first = publish("工作笔记", leaf);
        ArticleVO second = publish("分支移出", leaf);
        ArticleVO manual = publish("单独私密", child);
        articles.setPrivacy(manual.id(), manual.version(), true);
        String detail = "/articles/" + first.id();
        mvc.perform(get("/")).andExpect(content().string(containsString("工作笔记")));
        categories.updateCategory(root, new CategoryUpdateDTO("工作", null, 1L, false));
        mvc.perform(get(detail)).andExpect(status().isNotFound());
        mvc.perform(get("/")).andExpect(content().string(not(containsString("工作笔记"))));
        mvc.perform(get("/sitemap.xml")).andExpect(content().string(not(containsString(detail))));
        assertThat(articles.getArticle(first.id()).categoryHidden()).isTrue();
        categories.updateCategory(root, new CategoryUpdateDTO("工作", null, 2L, true));
        mvc.perform(get(detail)).andExpect(status().isOk());
        mvc.perform(get("/articles/" + manual.id())).andExpect(status().isNotFound());
        categories.updateCategory(root, new CategoryUpdateDTO("工作", null, 3L, false));

        ArticleVO outside = publish("正常移动", null);
        articles.moveArticles(new ArticleMoveDTO(List.of(new ArticleMoveDTO.Source(first.id(), leaf),
                new ArticleMoveDTO.Source(outside.id(), null)), target));
        assertThat(articles.getArticle(first.id()).privateArticle()).isTrue();
        assertThat(articles.getArticle(first.id()).categoryHidden()).isFalse();
        mvc.perform(get(detail)).andExpect(status().isNotFound());
        mvc.perform(get("/articles/" + outside.id())).andExpect(status().isOk());
        categories.updateCategory(child, new CategoryUpdateDTO("进行中", target, 1L, true));
        assertThat(articles.getArticle(second.id()).privateArticle()).isTrue();
        mvc.perform(get("/articles/" + second.id())).andExpect(status().isNotFound());
        privacy(first.id(), first.version(), false).andExpect(status().isOk());
        mvc.perform(get(detail)).andExpect(status().isOk());
        mvc.perform(get("/articles/" + second.id())).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("删除失败会回滚私密设置，删除隐藏分类后文章回到未分类仍私密")
    void retainPrivacyOnDelete(@Autowired CategoryService categories) throws Exception {
        long category = categories.createCategory(new CategoryCreateDTO("待删除目录", null)).id();
        ArticleVO post = publish("不随删除而公开", category);
        assertThatThrownBy(() -> categories.deleteCategory(category, 2)).isInstanceOf(BusinessException.class);
        assertThat(articles.getArticle(post.id()).privateArticle()).isFalse();
        categories.deleteCategory(category, 1);
        ArticleVO retained = articles.getArticle(post.id());
        assertThat(retained.categoryId()).isNull();
        assertThat(retained.privateArticle()).isTrue();
        mvc.perform(get("/articles/" + post.id())).andExpect(status().isNotFound());
        privacy(post.id(), post.version(), false).andExpect(status().isOk());
        mvc.perform(get("/articles/" + post.id())).andExpect(status().isOk());
    }

    private ArticleVO publish(String title, Long categoryId) {
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO(title, "", "文章正文", categoryId));
        return articles.publishArticle(draft.id(), draft.version());
    }

    private ResultActions privacy(long id, long version, boolean privateArticle) throws Exception {
        return mvc.perform(put("/api/admin/articles/{id}/privacy", id).with(user("admin").roles("ADMIN"))
                .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("""
                        {"version":%d,"privateArticle":%b}
                        """.formatted(version, privateArticle)));
    }
}
