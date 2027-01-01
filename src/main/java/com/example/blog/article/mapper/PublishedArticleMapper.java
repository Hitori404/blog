package com.example.blog.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.article.entity.PublishedArticle;
import com.example.blog.article.vo.ArticleLinkVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultType;
import org.apache.ibatis.session.ResultHandler;

import java.util.List;

/** 仅单篇详情支持授权阅读私密文章，其他查询只访问公开视图。 */
@Mapper
public interface PublishedArticleMapper extends BaseMapper<PublishedArticle> {
    /** 根据已核验的管理员角色或有效投稿账号读取发布快照，匿名时作者为空，无权或未发布返回 null。 */
    PublishedArticle getReadable(@Param("id") long id, @Param("administrator") boolean administrator,
                                 @Param("author") String author);

    /** 在读事务中按发布时间倒序流式处理可能含双链的发布稿，避免一次加载全部正文。 */
    @ResultType(PublishedArticle.class)
    void scanLinkSources(ResultHandler<PublishedArticle> handler);

    /** 批量查找非空标题数组中恰好对应一篇公开文章的目标。 */
    List<ArticleLinkVO> listUniqueTargets(@Param("titles") String[] titles);

    /** 统计标题匹配给定 ILIKE 模式的快照数量，null 匹配所有公开文章。 */
    long countByTitle(@Param("pattern") String pattern);

    /** 从非负偏移量起，按标识升序读取至多 limit 个公开文章标识，不加载标题或正文。 */
    List<Long> listPublishedIds(@Param("offset") long offset, @Param("limit") int limit);

    /** 按标题模式读取最多 pageSize 条公开摘要，优先使用游标，向前翻页时按升序返回供调用方反转。 */
    List<PublishedArticle> pageByTitle(@Param("pattern") String pattern,
                                      @Param("offset") long offset,
                                      @Param("pageSize") int pageSize,
                                      @Param("cursor") PublicationCursor cursor);
}
