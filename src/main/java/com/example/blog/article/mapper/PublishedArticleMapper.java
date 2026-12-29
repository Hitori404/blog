package com.example.blog.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.article.entity.PublishedArticle;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 公开查询只访问已发布文章表。 */
@Mapper
public interface PublishedArticleMapper extends BaseMapper<PublishedArticle> {
    /** 统计标题匹配给定 ILIKE 模式的快照数量，null 匹配所有已发布文章。 */
    long countByTitle(@Param("pattern") String pattern);

    /** 按标题模式读取最多 pageSize 条公开摘要，优先使用游标，向前翻页时按升序返回供调用方反转。 */
    List<PublishedArticle> pageByTitle(@Param("pattern") String pattern,
                                      @Param("offset") long offset,
                                      @Param("pageSize") int pageSize,
                                      @Param("cursor") PublicationCursor cursor);
}
