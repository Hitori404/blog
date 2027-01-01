package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.service.ReaderService;
import com.example.blog.article.vo.ArticleCategoryVO;
import com.example.blog.article.vo.ArticleLinkVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.CategoryVO;
import com.example.blog.article.vo.ReaderPageVO;
import com.example.blog.article.vo.ShelfCategoryVO;
import com.example.blog.support.PostgresTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** 通过临时 PostgreSQL 验证书架权限、引用解析和真实提交后的缓存失效。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never",
        "spring.application.name=reader-service"})
@Import(PostgresTestDatabase.class)
class ReaderServiceIT {
    private final ArticleService articles;
    private final CategoryService categories;
    private final ReaderService reader;
    private final TransactionTemplate transactions;

    @Autowired
    ReaderServiceIT(ArticleService articles, CategoryService categories, ReaderService reader,
                    TransactionTemplate transactions) {
        this.articles = articles;
        this.categories = categories;
        this.reader = reader;
        this.transactions = transactions;
    }

    @Test
    @Transactional
    @WithMockUser(roles = "ADMIN")
    @DisplayName("按标识生成多级路径和分支篇数，隐藏空目录、私有祖先及未发布标题")
    void showOnlyPublicBranches() {
        CategoryVO root = categories.createCategory(new CategoryCreateDTO("技术 / 日记", null, true));
        CategoryVO child = categories.createCategory(new CategoryCreateDTO("开发", root.id(), true));
        CategoryVO leaf = categories.createCategory(new CategoryCreateDTO("开发", child.id(), true));
        CategoryVO empty = categories.createCategory(new CategoryCreateDTO("草稿箱", root.id(), true));
        articles.createArticle(new ArticleCreateDTO("尚未发布", "", "[[目录]]", empty.id()));
        publish("目录", "导航", root.id());
        ArticleVO post = publish("例子", "正文", leaf.id());
        articles.updateArticle(post.id(), new ArticleUpdateDTO("草稿", "", "修订", post.version()));

        ReaderPageVO page = reader.getPage(post.id());
        assertThat(page.categoryPath()).extracting(ArticleCategoryVO::id)
                .containsExactly(root.id(), child.id(), leaf.id());
        assertThat(page.shelf()).hasSize(1);
        ShelfCategoryVO branch = page.shelf().getFirst();
        assertThat(branch.total()).isEqualTo(2);
        assertThat(branch.children()).extracting(ShelfCategoryVO::id).containsExactly(child.id());
        assertThat(branch.children().getFirst().children().getFirst().articles())
                .containsExactly(new ShelfCategoryVO.Entry(post.id(), "例子"));

        categories.updateCategory(child.id(), new CategoryUpdateDTO("私有目录", root.id(), child.version(), false));
        ReaderPageVO hidden = reader.getPage(post.id());
        assertThat(hidden.post().privateArticle()).isTrue();
        assertThat(hidden.categoryPath()).isEmpty();
        assertThat(hidden.shelf().getFirst().children()).isEmpty();
        assertThat(hidden.shelf().getFirst().total()).isOne();
    }

    @Test
    @DisplayName("双链仅使用已发布快照并去重，重名、撤回、删除和改名后立即更新，回滚不污染缓存")
    void resolveSnapshotsAfterCommit() {
        ArticleVO target = publish("目标", "正文", null);
        ArticleVO source = publish("来源", "[[目标|别名]] [[目标]] [[来源]]", null);
        assertThat(reader.getPage(source.id()).mentions()).extracting(ArticleLinkVO::id).containsExactly(target.id());
        assertThat(reader.getPage(source.id()).html()).contains("data-summary=\"公开摘要\"", ">别名</a>");
        assertThat(reader.getPage(target.id()).backlinks()).extracting(ArticleLinkVO::id).containsExactly(source.id());

        ArticleVO edit = articles.updateArticle(target.id(),
                new ArticleUpdateDTO("目标", "新版摘要", "[[来源]]", target.version()));
        assertThat(reader.getPage(source.id()).backlinks()).isEmpty();
        assertThat(reader.getPage(source.id()).html()).doesNotContain("新版摘要");
        ArticleVO updated = articles.publishArticle(edit.id(), edit.version());
        assertThat(reader.getPage(source.id()).html()).contains("新版摘要");
        assertThat(reader.getPage(source.id()).backlinks()).extracting(ArticleLinkVO::id).containsExactly(target.id());
        transactions.executeWithoutResult(status -> {
            articles.unpublishArticle(updated.id(), updated.version());
            assertNoLinks(source.id());
            status.setRollbackOnly();
        });
        assertThat(reader.getPage(source.id()).html()).contains("新版摘要");

        ArticleVO duplicate = publish("目标", "同名文章", null);
        assertNoLinks(source.id());
        assertThat(reader.getPage(target.id()).backlinks()).isEmpty();
        articles.deleteArticle(duplicate.id(), duplicate.version());
        assertThat(reader.getPage(source.id()).html()).contains("新版摘要");
        ArticleVO rename = articles.updateArticle(target.id(),
                new ArticleUpdateDTO("改名后", "新标题摘要", "正文", updated.version()));
        articles.publishArticle(rename.id(), rename.version());
        assertNoLinks(source.id());
        ArticleVO replacement = publish("目标", "新文章", null);
        assertThat(reader.getPage(source.id()).mentions()).extracting(ArticleLinkVO::id)
                .containsExactly(replacement.id());
        articles.unpublishArticle(replacement.id(), replacement.version());
        assertNoLinks(source.id());
        ArticleVO another = publish("目标", "替换", null);
        assertThat(reader.getPage(source.id()).html()).contains("wiki-link");
        articles.deleteArticle(another.id(), another.version());
        assertNoLinks(source.id());
    }

    private void assertNoLinks(long id) {
        ReaderPageVO page = reader.getPage(id);
        assertThat(page.mentions()).isEmpty();
        assertThat(page.html()).contains("别名").doesNotContain("wiki-link", "data-summary");
    }

    private ArticleVO publish(String title, String content, Long categoryId) {
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO(title, "公开摘要", content, categoryId));
        return articles.publishArticle(draft.id(), draft.version());
    }
}
