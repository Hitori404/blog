package com.example.blog.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.article.entity.Category;
import com.example.blog.article.entity.PublishedArticle;
import com.example.blog.article.vo.ArticleCategoryVO;
import com.example.blog.article.vo.PublicCategoryVO;
import org.apache.ibatis.annotations.MapKey;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 后台分类的持久化与行锁，以及受公开范围约束的访客分类查询。 */
@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
    /** 锁定目标分类直到事务结束，分类不存在时返回 null。 */
    Long lockById(@Param("id") long id);

    /** 按标识顺序锁定指定顶层分类及可选的直属分类，供调用方在锁内核对实际层级。 */
    List<Category> lockBranch(@Param("rootName") String rootName, @Param("childId") Long childId);

    /** 按标识顺序锁定现有节点，供更改父子关系前检查祖先链。 */
    List<Category> lockTree();

    /** 移出或删除已锁定的隐藏分类前，让原分支内文章保留私密状态，返回实际修改的篇数。 */
    int retainPrivacy(@Param("id") long id);

    /** 统计有公开文章的可见分类，id 为空时返回整个公开目录。 */
    List<PublicCategoryVO> listVisible(@Param("id") Long id);

    /** 读取公开分类和直属文章，分类内按发布时间升序排列，同时发布时按文章标识升序排列。 */
    List<ShelfRow> listShelf();

    /** 分页读取可见分类及其公开后代的发布摘要，不读取草稿内容。 */
    List<PublishedArticle> pagePublished(@Param("id") long id, @Param("offset") long offset,
                                         @Param("limit") int limit);

    /** 根据非空文章标识列表批量读取有效分类，未公开的分类不进入结果。 */
    @MapKey("articleId")
    Map<Long, ArticleCategoryVO> listArticleCategories(@Param("ids") List<Long> ids);
}
