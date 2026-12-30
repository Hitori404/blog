package com.example.blog.article.service.impl;

import com.example.blog.article.mapper.ShelfRow;
import com.example.blog.article.vo.ArticleCategoryVO;
import com.example.blog.article.vo.ShelfCategoryVO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 按标识还原公开分类树和面包屑；名称可以包含分隔符，也可在不同分支重复。 */
final class ReaderShelf {
    private final Map<Long, ShelfRow> folders = new HashMap<>();
    private final Map<Long, List<ShelfRow>> children = new HashMap<>();
    private final Map<Long, List<ShelfCategoryVO.Entry>> articles = new HashMap<>();
    private final List<ArticleCategoryVO> path = new ArrayList<>();

    ReaderShelf(List<ShelfRow> rows, long articleId) {
        ShelfRow current = null;
        for (ShelfRow row : rows) {
            if (folders.putIfAbsent(row.id(), row) == null) {
                children.computeIfAbsent(row.parentId(), key -> new ArrayList<>()).add(row);
            }
            if (row.articleId() != null) {
                articles.computeIfAbsent(row.id(), key -> new ArrayList<>())
                        .add(new ShelfCategoryVO.Entry(row.articleId(), row.title()));
                if (row.articleId() == articleId) {
                    current = row;
                }
            }
        }
        while (current != null) {
            path.add(new ArticleCategoryVO(articleId, current.id(), current.name()));
            current = folders.get(current.parentId());
        }
    }

    List<ArticleCategoryVO> categoryPath() {
        return path.reversed();
    }

    List<ShelfCategoryVO> roots() {
        return branches(null);
    }

    /** 从叶子向上累计篇数，整条分支没有公开文章时连同父入口一起省略。 */
    private List<ShelfCategoryVO> branches(Long parentId) {
        List<ShelfCategoryVO> result = new ArrayList<>();
        for (ShelfRow folder : children.getOrDefault(parentId, List.of())) {
            List<ShelfCategoryVO> nested = branches(folder.id());
            List<ShelfCategoryVO.Entry> entries = articles.getOrDefault(folder.id(), List.of());
            long total = entries.size() + nested.stream().mapToLong(ShelfCategoryVO::total).sum();
            if (total > 0) {
                result.add(new ShelfCategoryVO(folder.id(), folder.name(), total, nested, entries));
            }
        }
        return result;
    }
}
