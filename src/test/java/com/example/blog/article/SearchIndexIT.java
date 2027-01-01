package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticleVO;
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

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 用真实模板、安全过滤器和隔离的发布快照验证匿名抓取结果。 */
@SpringBootTest(properties = {"spring.flyway.enabled=true", "spring.sql.init.mode=never",
        "blog.public-url=https://blog.example.org/"})
@Import(PostgresTestDatabase.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class SearchIndexIT {
    private static final String SITE = "https://blog.example.org";
    private final MockMvc mvc;
    private final ArticleService articles;

    @Autowired
    SearchIndexIT(MockMvc mvc, ArticleService articles) {
        this.mvc = mvc;
        this.articles = articles;
    }

    @Test
    @DisplayName("访客可下载 96 像素 PNG 图标，空首页仍使用原 SVG 插图")
    void serveIcon() throws Exception {
        byte[] png = mvc.perform(get("/favicon.png")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG))
                .andReturn().getResponse().getContentAsByteArray();
        BufferedImage icon = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(icon.getWidth()).isEqualTo(96);
        assertThat(icon.getHeight()).isEqualTo(96);
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(content().string(containsString("src=\"/bocchi-icon.svg\"")));
    }

    @Test
    @DisplayName("规范网址使用配置域名和当前页面路径，去掉跟踪参数与游标，搜索和后台不指向首页")
    void renderCanonicalLinks(@Autowired CategoryService categories) throws Exception {
        long category = categories.createCategory(new CategoryCreateDTO("公开分类", null, true)).id();
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO("公开文章", "", "正文", category));
        articles.publishArticle(draft.id(), draft.version());
        for (String path : List.of("/", "/archive", "/about", "/categories", "/categories/" + category,
                "/articles/" + draft.id())) {
            mvc.perform(get(path).header("Host", "other.example.org").param("utm_source", "test"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString(
                            "rel=\"icon\" type=\"image/png\" sizes=\"96x96\" href=\"/favicon.png\"")))
                    .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + SITE + path + "\"")));
        }
        mvc.perform(get("/archive?page=2&cursor=old")).andExpect(status().isOk())
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"" + SITE + "/archive?page=2\"")));
        for (String path : List.of("/search?q=java", "/?q=java", "/admin/login")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("rel=\"canonical\""))));
        }
    }

    @Test
    @DisplayName("爬虫规则使用纯文本，站点地图与规范网址共用配置域名")
    void advertiseSitemap() throws Exception {
        mvc.perform(get("/robots.txt").header("Host", "other.example.org")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string("User-agent: *\nAllow: /\n\nSitemap: " + SITE + "/sitemap.xml\n"));
    }

    @Test
    @DisplayName("站点地图仅列首页、归档和已发布文章，发布、撤回和删除后同步变化")
    void followPublications() throws Exception {
        ArticleVO first = articles.createArticle(new ArticleCreateDTO("第一篇", "", "正文"));
        ArticleVO second = articles.createArticle(new ArticleCreateDTO("第二篇", "", "正文"));
        assertSitemap();
        ArticleVO published = articles.publishArticle(first.id(), first.version());
        assertSitemap(first.id());
        ArticleVO another = articles.publishArticle(second.id(), second.version());
        assertSitemap(first.id(), second.id());
        articles.unpublishArticle(published.id(), published.version());
        assertSitemap(second.id());
        articles.deleteArticle(another.id(), another.version());
        assertSitemap();
    }

    @Test
    @DisplayName("超过五万个网址时根文件列出分片，第一份含首页和归档，第二份从下一篇开始")
    void splitSitemap(@Autowired JdbcTemplate jdbc) throws Exception {
        jdbc.update("""
                WITH drafts AS (
                    INSERT INTO article (id, title, summary, content, version, created_at, updated_at)
                    SELECT n, '文章', '', '正文', 1, now(), now() FROM generate_series(1, 49999) AS ids(n)
                    RETURNING id, title, summary, content, version, updated_at
                )
                INSERT INTO published_article (article_id, title, summary, content, version, published_at)
                SELECT id, title, summary, content, version, updated_at FROM drafts
                """);

        mvc.perform(get("/sitemap.xml")).andExpect(status().isOk()).andExpect(content().xml("""
                <sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
                    <sitemap><loc>%s/sitemap-1.xml</loc></sitemap>
                    <sitemap><loc>%s/sitemap-2.xml</loc></sitemap>
                </sitemapindex>
                """.formatted(SITE, SITE)));
        String first = mvc.perform(get("/sitemap-1.xml")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> locations = Pattern.compile("<loc>([^<]+)</loc>").matcher(first).results()
                .map(match -> match.group(1)).toList();
        List<String> expected = Stream.concat(Stream.of(SITE + "/", SITE + "/archive"),
                IntStream.rangeClosed(1, 49_998).mapToObj(id -> SITE + "/articles/" + id)).toList();
        assertThat(locations).containsExactlyElementsOf(expected);
        mvc.perform(get("/sitemap-2.xml")).andExpect(status().isOk()).andExpect(content().xml("""
                <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
                    <url><loc>%s/articles/49999</loc></url>
                </urlset>
                """.formatted(SITE)));
        mvc.perform(get("/sitemap-3.xml")).andExpect(status().isNotFound());
    }

    private void assertSitemap(long... ids) throws Exception {
        StringBuilder xml = new StringBuilder("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">");
        xml.append("<url><loc>").append(SITE).append("/</loc></url>");
        xml.append("<url><loc>").append(SITE).append("/archive</loc></url>");
        for (long id : ids) {
            xml.append("<url><loc>").append(SITE).append("/articles/").append(id).append("</loc></url>");
        }
        mvc.perform(get("/sitemap.xml").header("Host", "other.example.org")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andExpect(content().xml(xml.append("</urlset>").toString()));
    }
}
