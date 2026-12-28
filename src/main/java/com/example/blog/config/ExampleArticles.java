package com.example.blog.config;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.vo.ArticleVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 仅显式指定 blog.examples=true 且文章库为空时，加载随程序附带的本地示例。 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "blog.examples", havingValue = "true")
class ExampleArticles implements ApplicationRunner {
    private final ArticleService articles;

    /** 以一次事务导入三篇可编辑的示例，缺少示例文件时回滚。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments args) throws IOException {
        if (!articles.listArticles().isEmpty()) {
            return;
        }
        add("一只猫与 Markdown 写作指南", "从一段午后的小事开始，试试引用、列表和代码块，给文字留一点呼吸的空间。", "writing");
        add("开往夏天的海边列车", "傍晚六点，海面被夕阳染成橘子汽水的颜色。记录一段没有目的地的短途旅行。", "train");
        add("用 Java 搭一间自己的博客", "从一张写字桌到一个能发布文章的小站，聊聊草稿、公开版本和 Codex 写作助手。", "java");
    }

    private void add(String title, String summary, String key) throws IOException {
        String text = new ClassPathResource("examples/" + key + ".md").getContentAsString(StandardCharsets.UTF_8);
        ArticleVO draft = articles.createArticle(new ArticleCreateDTO(title, summary, text));
        articles.publishArticle(draft.id(), draft.version());
    }
}
