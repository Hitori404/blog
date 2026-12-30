package com.example.blog.article.service;

import com.example.blog.article.vo.ArticleCategoryVO;
import com.example.blog.article.vo.PublicCategoryPageVO;
import com.example.blog.article.vo.PublicCategoryVO;

import java.util.List;
import java.util.Map;

/** 访客分类浏览，只展示公开分支下的已发布内容。 */
public interface PublicCategoryService {
    /** 按完整路径列出非空的公开分类与篇数。 */
    List<PublicCategoryVO> listCategories();

    /** 返回指定分类和公开子分类的文章，页码从 1 开始。分类不可见、为空或页码无效时抛出业务异常。 */
    PublicCategoryPageVO pageArticles(long categoryId, int page);

    /** 按给定文章标识查找公开分类，未发布、未分类及隐藏分支不返回条目。 */
    Map<Long, ArticleCategoryVO> listArticleCategories(List<Long> articleIds);
}
