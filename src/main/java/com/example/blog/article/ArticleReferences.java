package com.example.blog.article;

import com.example.blog.article.vo.ArticleLinkVO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 同一批公开快照的双向引用，两个方向只记录唯一解析成功的跨文章链接。 */
public final class ArticleReferences {
    private final Map<Long, List<ArticleLinkVO>> mentions = new HashMap<>();
    private final Map<Long, List<ArticleLinkVO>> backlinks = new HashMap<>();

    /**
     * 以来源的发布时间倒序和正文中的出现顺序构建索引，保留两个方向各自的顺序。
     *
     * @param sources 公开来源及该文提到的去重标题，按发布时间从新到旧排列
     * @param uniqueTargets 所有匹配到的标题唯一的公开目标
     */
    public ArticleReferences(Map<ArticleLinkVO, List<String>> sources, List<ArticleLinkVO> uniqueTargets) {
        Map<String, ArticleLinkVO> targets = new HashMap<>();
        for (ArticleLinkVO target : uniqueTargets) {
            targets.put(target.title(), target);
        }
        sources.forEach((source, titles) -> {
            for (String title : titles) {
                ArticleLinkVO target = targets.get(title);
                if (target != null && target.id() != source.id()) {
                    mentions.computeIfAbsent(source.id(), key -> new ArrayList<>()).add(target);
                    backlinks.computeIfAbsent(target.id(), key -> new ArrayList<>()).add(source);
                }
            }
        });
        mentions.replaceAll((id, entries) -> List.copyOf(entries));
        backlinks.replaceAll((id, entries) -> List.copyOf(entries));
    }

    /** 返回当前文章提到的其他公开文章，没有有效引用时返回空列表。 */
    public List<ArticleLinkVO> mentions(long articleId) {
        return mentions.getOrDefault(articleId, List.of());
    }

    /** 返回其他引用了本文的公开文章，没有有效引用时返回空列表。 */
    public List<ArticleLinkVO> backlinks(long articleId) {
        return backlinks.getOrDefault(articleId, List.of());
    }
}
