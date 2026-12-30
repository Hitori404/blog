package com.example.blog.article;

import com.example.blog.article.vo.ArticleLinkVO;
import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只渲染 Markdown 语法生成的元素；禁止内嵌 HTML 和危险 URL。 */
@Component
public class Markdown {
    private static final Pattern REFERENCE = Pattern.compile("\\[\\[([^\\[\\]|\\r\\n]+)(?:\\|([^\\[\\]\\r\\n]*))?]]");
    private final List<Extension> extensions = List.of(TablesExtension.create());
    private final Parser parser = Parser.builder().extensions(extensions).build();
    private final HtmlRenderer renderer = createRenderer(Map.of());

    /** 交给 CommonMark 统一转义属性，只有本次解析新建的 Link 节点才有文章预览。 */
    private HtmlRenderer createRenderer(Map<Node, ArticleLinkVO> previews) {
        return HtmlRenderer.builder().extensions(extensions).escapeHtml(true).sanitizeUrls(true)
                .attributeProviderFactory(context -> (node, tag, attrs) -> {
                    if (node instanceof FencedCodeBlock block && "code".equals(tag)
                            && block.getInfo().chars().anyMatch(Character::isWhitespace)) {
                        attrs.put("data-info", block.getInfo());
                    }
                    ArticleLinkVO preview = previews.get(node);
                    if (preview != null) {
                        attrs.put("class", "wiki-link");
                        attrs.put("data-title", preview.title());
                        attrs.put("data-summary", preview.summary());
                    }
                }).build();
    }

    /** 接受非空 Markdown 字符串，返回可嵌入正文区域的 HTML。 */
    public String render(String content) {
        return renderer.render(parser.parse(content));
    }

    /** 从已发布的 Markdown 中提取双链目标标题，按首次出现顺序去重。 */
    public List<String> referencedTitles(String content) {
        Set<String> titles = new LinkedHashSet<>();
        visitProse(parser.parse(content), text -> {
            Matcher matcher = REFERENCE.matcher(text.getLiteral());
            while (matcher.find()) {
                String title = matcher.group(1).strip();
                if (!title.isEmpty()) {
                    titles.add(title);
                }
            }
        });
        return List.copyOf(titles);
    }

    /** 用当前正文可唯一定位的公开目标渲染双链。重名、失效或自引用时仅展示文字。 */
    public String renderArticle(String content, List<ArticleLinkVO> mentions) {
        if (!content.contains("[[")) {
            return render(content);
        }
        Map<String, ArticleLinkVO> targets = new HashMap<>();
        for (ArticleLinkVO mention : mentions) {
            targets.put(mention.title(), mention);
        }
        Map<Node, ArticleLinkVO> previews = new IdentityHashMap<>();
        Node document = parser.parse(content);
        visitProse(document, text -> replaceReferences(text, targets, previews));
        return createRenderer(previews).render(document);
    }

    private void replaceReferences(Text text, Map<String, ArticleLinkVO> targets, Map<Node, ArticleLinkVO> previews) {
        String literal = text.getLiteral();
        Matcher matcher = REFERENCE.matcher(literal);
        int offset = 0;
        while (matcher.find()) {
            String title = matcher.group(1).strip();
            if (title.isEmpty()) {
                continue;
            }
            if (offset < matcher.start()) {
                text.insertBefore(new Text(literal.substring(offset, matcher.start())));
            }
            String alias = matcher.group(2);
            Text label = new Text(alias == null || alias.isBlank() ? title : alias.strip());
            ArticleLinkVO target = targets.get(title);
            if (target == null) {
                text.insertBefore(label);
            } else {
                Link link = new Link("/articles/" + target.id(), null);
                link.appendChild(label);
                previews.put(link, target);
                text.insertBefore(link);
            }
            offset = matcher.end();
        }
        if (offset > 0) {
            text.setLiteral(literal.substring(offset));
        }
    }

    /** 只访问正文文本。代码是独立的叶节点，已有链接和图片的子节点必须整棵跳过。 */
    private void visitProse(Node document, Consumer<Text> visitor) {
        document.accept(new AbstractVisitor() {
            /** 现有链接保留 Markdown 解析结果，避免出现嵌套锚点。 */
            @Override
            public void visit(Link link) {
            }

            /** 图片的替代文字不参与引用。 */
            @Override
            public void visit(Image image) {
            }

            /** 对同一类文本节点执行提取或渲染。 */
            @Override
            public void visit(Text text) {
                visitor.accept(text);
            }
        });
    }
}
