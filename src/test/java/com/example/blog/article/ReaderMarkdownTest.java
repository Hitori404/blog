package com.example.blog.article;

import com.example.blog.article.vo.ArticleLinkVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 以同一份 Markdown 验证引用提取和正文渲染，避免目录与正文产生两套语义。 */
class ReaderMarkdownTest {
    private final Markdown markdown = new Markdown();

    @Test
    @DisplayName("扩展围栏信息只写入 code 属性，普通围栏和代码原文不变")
    void exposeFenceInfo() {
        assertThat(markdown.render("""
                ```java title="a&b.java" {1,3-5}
                List<String> words;
                ```
                ```mermaid
                graph TD
                ```
                """)).contains("<pre><code class=\"language-java\" data-info=\"java title=&quot;a&amp;b.java&quot; {1,3-5}\">",
                "List&lt;String&gt; words;\n", "<pre><code class=\"language-mermaid\">graph TD\n");
    }

    @Test
    @DisplayName("双链忽略代码、图片及已有链接，重复引用保持首次出现顺序，别名和预览属性安全转义")
    void distinguishMarkdownContexts() {
        String source = """
                **[[ A & B | C & D ]]** 与 [[第二篇]][[A & B]]，另见 [[失效|原文]]。
                [链接 [[不替换]]](https://example.org) ![[[图片]]](test.png)
                `[[内联]]`

                    [[缩进代码]]

                ```mermaid
                graph LR
                A[[节点]]
                ```
                """;
        assertThat(markdown.referencedTitles(source)).containsExactly("A & B", "第二篇", "失效");
        String html = markdown.renderArticle(source, List.of(
                new ArticleLinkVO(1, "A & B", "\"/><script>"),
                new ArticleLinkVO(2, "第二篇", "")));
        assertThat(html).contains("class=\"wiki-link\"", "href=\"/articles/1\"", "data-title=\"A &amp; B\"",
                "data-summary=\"&quot;/&gt;&lt;script&gt;\"", ">C &amp; D</a>", ">第二篇</a>", ">A &amp; B</a>",
                "另见 原文。", "href=\"https://example.org\"", "链接 [[不替换]]", "alt=\"[[图片]]\"",
                "<code>[[内联]]</code>", "[[缩进代码]]", "A[[节点]]").doesNotContain("<script>");
    }
}
