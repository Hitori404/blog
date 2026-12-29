package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.ArticleSummaryVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.PublishedArticleVO;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.support.PostgresTestDatabase;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 使用独立 PostgreSQL 验证真实 SQL、事务提交及不同编辑窗口的并发操作。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never"})
@Import(PostgresTestDatabase.class)
class ArticleServiceIT {

    private final ArticleService service;

    @Autowired
    ArticleServiceIT(ArticleService service) {
        this.service = service;
    }

    @AfterEach
    void removeTestArticles() {
        for (ArticleSummaryVO article : service.listArticles()) {
            service.deleteArticle(article.id(), article.version());
        }
    }

    @Test
    @DisplayName("草稿不可见，编辑已发布文章时仍保留原始快照，重发后才切换")
    void publishAndEditArticle() {
        ArticleVO draft = service.createArticle(new ArticleCreateDTO("初稿", "第一版", "# 一"));
        long id = draft.id();
        assertThat(draft.version()).isEqualTo(1);
        assertThat(draft.published()).isFalse();
        assertThat(draft.modified()).isFalse();
        assertThat(service.pagePublishedArticles(null, 1, 10).items()).isEmpty();
        assertMissingPublicArticle(id);

        ArticleVO first = service.publishArticle(id, draft.version());
        assertThat(first.published()).isTrue();
        assertThat(first.modified()).isFalse();
        PublishedArticleVO snapshot = service.getPublishedArticle(id);
        assertThat(snapshot).isEqualTo(new PublishedArticleVO(id, "初稿", "第一版", "# 一", first.publishedAt()));

        ArticleVO edited = service.updateArticle(id, new ArticleUpdateDTO("定稿", "第二版", "# 二", first.version()));
        assertThat(edited.modified()).isTrue();
        assertThat(service.listArticles()).singleElement().satisfies(article -> {
            assertThat(article.title()).isEqualTo("定稿");
            assertThat(article.published()).isTrue();
            assertThat(article.modified()).isTrue();
        });
        assertThat(service.getPublishedArticle(id)).isEqualTo(snapshot);
        assertThat(service.pagePublishedArticles("定稿", 1, 10).total()).isZero();

        ArticleVO republished = service.publishArticle(id, edited.version());
        assertThat(republished.modified()).isFalse();
        assertThat(service.getPublishedArticle(id)).isEqualTo(
                new PublishedArticleVO(id, "定稿", "第二版", "# 二", republished.publishedAt()));
        ArticleVO unpublished = service.unpublishArticle(id, republished.version());
        assertThat(unpublished.published()).isFalse();
        assertThat(unpublished.modified()).isFalse();
        assertThat(unpublished.publishedAt()).isNull();
        assertThat(service.getArticle(id).content()).isEqualTo("# 二");
        assertMissingPublicArticle(id);
    }

    @Test
    @DisplayName("空正文允许保存，发布失败后版本和原发布内容保持不变")
    void rollbackInvalidPublication() {
        ArticleVO post = publish("标题");
        ArticleVO edited = service.updateArticle(post.id(), new ArticleUpdateDTO("空草稿", null, "  \n", post.version()));
        assertThatThrownBy(() -> service.publishArticle(post.id(), edited.version()))
                .isInstanceOf(BusinessException.class).hasMessage(ArticleErrorCode.EMPTY_CONTENT.getMessage());
        assertThat(service.getArticle(post.id())).isEqualTo(edited);
        assertThat(service.getPublishedArticle(post.id()).title()).isEqualTo("标题");
    }

    @Test
    @DisplayName("旧版本不能更新、重发、撤回或删除，正常删除同步移除公开文章")
    void rejectStaleWrites() {
        ArticleVO post = publish("当前文章");
        long id = post.id();
        long stale = post.version() - 1;
        String conflict = ArticleErrorCode.VERSION_CONFLICT.getMessage();
        assertThatThrownBy(() -> service.updateArticle(id, new ArticleUpdateDTO("覆盖", "", "过期", stale)))
                .isInstanceOf(BusinessException.class).hasMessage(conflict);
        assertThatThrownBy(() -> service.publishArticle(id, stale))
                .isInstanceOf(BusinessException.class).hasMessage(conflict);
        assertThatThrownBy(() -> service.unpublishArticle(id, stale))
                .isInstanceOf(BusinessException.class).hasMessage(conflict);
        assertThatThrownBy(() -> service.deleteArticle(id, stale))
                .isInstanceOf(BusinessException.class).hasMessage(conflict);
        assertThat(service.getArticle(id)).isEqualTo(post);
        assertThat(service.getPublishedArticle(id).title()).isEqualTo("当前文章");

        service.deleteArticle(id, post.version());
        assertMissingPublicArticle(id);
        assertThatThrownBy(() -> service.getArticle(id)).isInstanceOf(BusinessException.class)
                .hasMessage(ArticleErrorCode.ARTICLE_NOT_FOUND.getMessage());
        assertThatThrownBy(() -> service.publishArticle(id, post.version())).isInstanceOf(BusinessException.class)
                .hasMessage(ArticleErrorCode.ARTICLE_NOT_FOUND.getMessage());
    }

    @Test
    @DisplayName("公开标题搜索忽略英文大小写，百分号和下划线按字面匹配，分页倒序且无重复")
    void searchPublicArticles() {
        publish("Java 100%_");
        publish("JAVA 100个");
        ArticleVO latest = publish("java 100%_进阶");
        service.createArticle(new ArticleCreateDTO("Java 100%_草稿", null, null));

        ArticlePageVO first = service.pagePublishedArticles("JAVA 100%_", 1, 1);
        ArticlePageVO second = service.pagePublishedArticles("jAvA 100%_", 2, 1);
        assertThat(first.total()).isEqualTo(2);
        assertThat(first.totalPages()).isEqualTo(2);
        assertThat(first.items()).singleElement().satisfies(item -> assertThat(item.id()).isEqualTo(latest.id()));
        assertThat(second.items()).singleElement().satisfies(item -> assertThat(item.title()).isEqualTo("Java 100%_"));
        assertThat(service.pagePublishedArticles(" ", 1, 10).total()).isEqualTo(3);
        assertThat(service.pagePublishedArticles("'", 1, 10).items()).isEmpty();
        assertThat(service.pagePublishedArticles(null, Integer.MAX_VALUE, 10).items()).isEmpty();
    }

    @Test
    @DisplayName("标题必填，正文最多十万字符，分页参数越界时返回业务错误")
    void validateArticle() {
        assertThatThrownBy(() -> service.createArticle(new ArticleCreateDTO(" ", null, null)))
                .isInstanceOf(ConstraintViolationException.class);
        String maximum = "字".repeat(100_000);
        ArticleVO draft = service.createArticle(new ArticleCreateDTO(" 标题 ", null, maximum));
        assertThat(draft.title()).isEqualTo("标题");
        assertThat(service.getArticle(draft.id()).content()).isEqualTo(maximum);
        ArticleUpdateDTO oversized = new ArticleUpdateDTO("标题", null, maximum + "字", draft.version());
        assertThatThrownBy(() -> service.updateArticle(draft.id(), oversized))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> service.pagePublishedArticles(null, 0, 10))
                .isInstanceOf(BusinessException.class).hasMessage(ArticleErrorCode.INVALID_PAGE.getMessage());
        assertThatThrownBy(() -> service.pagePublishedArticles(null, 1, 101))
                .isInstanceOf(BusinessException.class).hasMessage(ArticleErrorCode.INVALID_PAGE.getMessage());
    }

    @Test
    @DisplayName("中文输入法产生的全角空格不能单独用作草稿标题")
    void rejectBlankChineseTitles() {
        String spaces = "\u3000\u3000";
        assertThatThrownBy(() -> service.createArticle(new ArticleCreateDTO(spaces, null, null)))
                .isInstanceOf(ConstraintViolationException.class);
        ArticleVO draft = service.createArticle(new ArticleCreateDTO("原标题", null, null));
        ArticleUpdateDTO changes = new ArticleUpdateDTO(spaces, null, null, draft.version());
        assertThatThrownBy(() -> service.updateArticle(draft.id(), changes))
                .isInstanceOf(ConstraintViolationException.class);
        assertThat(service.getArticle(draft.id())).isEqualTo(draft);
    }

    @Test
    @DisplayName("两个页面同时保存同一版本时仅有一方成功，另一方收到冲突")
    void allowOnlyOneConcurrentUpdate() throws Exception {
        ArticleVO draft = service.createArticle(new ArticleCreateDTO("原稿", null, null));
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<String> first = executor.submit(() -> saveConcurrently(start, draft, "第一份"));
            Future<String> second = executor.submit(() -> saveConcurrently(start, draft, "第二份"));
            List<String> results = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            ArticleVO saved = service.getArticle(draft.id());
            assertThat(saved.title()).isIn("第一份", "第二份");
            assertThat(saved.version()).isEqualTo(draft.version() + 1);
            assertThat(results).containsExactlyInAnyOrder(saved.title(), ArticleErrorCode.VERSION_CONFLICT.getMessage());
        }
    }

    private String saveConcurrently(CyclicBarrier barrier, ArticleVO draft, String title) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        ArticleUpdateDTO changes = new ArticleUpdateDTO(title, "", "正文", draft.version());
        try {
            return service.updateArticle(draft.id(), changes).title();
        } catch (BusinessException exception) {
            return exception.getMessage();
        }
    }

    private ArticleVO publish(String title) {
        ArticleVO draft = service.createArticle(new ArticleCreateDTO(title, null, "正文"));
        return service.publishArticle(draft.id(), draft.version());
    }

    private void assertMissingPublicArticle(long id) {
        assertThatThrownBy(() -> service.getPublishedArticle(id)).isInstanceOf(BusinessException.class)
                .hasMessage(ArticleErrorCode.ARTICLE_NOT_FOUND.getMessage());
    }
}
