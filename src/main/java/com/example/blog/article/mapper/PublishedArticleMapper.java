package com.example.blog.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.article.entity.PublishedArticle;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 公开查询只访问已发布文章表。 */
@Mapper
public interface PublishedArticleMapper extends BaseMapper<PublishedArticle> {
    /** 统计标题包含指定子串的快照数量，空串匹配所有文章。 */
    long countByTitle(@Param("keyword") String keyword);

    /** 从第 offset 条开始按发布时间倒序读取最多 pageSize 条公开摘要。 */
    List<PublishedArticle> pageByTitle(@Param("keyword") String keyword,
                                      @Param("offset") long offset,
                                      @Param("pageSize") int pageSize);
}
