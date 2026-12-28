package com.example.blog.article;

import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.springframework.stereotype.Component;

import java.util.List;

/** 只渲染 Markdown 语法生成的元素；禁止内嵌 HTML 和危险 URL。 */
@Component
public class Markdown {
    private final List<Extension> extensions = List.of(TablesExtension.create());
    private final Parser parser = Parser.builder().extensions(extensions).build();
    private final HtmlRenderer renderer = HtmlRenderer.builder().extensions(extensions)
            .escapeHtml(true).sanitizeUrls(true).build();

    /** 接受非空 Markdown 字符串，返回可嵌入正文区域的 HTML。 */
    public String render(String content) {
        return renderer.render(parser.parse(content));
    }
}
