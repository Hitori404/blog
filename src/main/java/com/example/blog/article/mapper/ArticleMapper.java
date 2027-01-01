package com.example.blog.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.article.dto.ArticleDeleteDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.entity.Article;
import com.example.blog.article.vo.ArticleRevisionSummaryVO;
import com.example.blog.article.vo.ArticleRevisionVO;
import com.example.blog.article.vo.DashboardSelectionVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 后台草稿读写，联合查询避免逐条加载快照。 */
@Mapper
public interface ArticleMapper extends BaseMapper<Article> {
    /** 仅查询指定文章的版本号和时间，按版本从新到旧返回。 */
    List<ArticleRevisionSummaryVO> listRevisions(@Param("id") long id);

    /** 按文章与版本联合定位私有内容，找不到时返回 null。 */
    ArticleRevisionVO getRevision(@Param("id") long id, @Param("version") long version);

    /** 返回单篇草稿及发布状态，不存在时为 null。 */
    Article getWithPublication(@Param("id") long id);

    /** 按最近修改时间倒序返回草稿及发布状态，省略正文。 */
    List<Article> listWithPublication();

    /** 统计筛选范围的文章总数，不受分页影响。 */
    long countDashboard(@Param("filter") DashboardFilter filter);

    /** 按最近修改时间和标识倒序读取指定范围，不读取正文。 */
    List<Article> pageDashboard(@Param("filter") DashboardFilter filter,
                                @Param("offset") long offset, @Param("limit") int limit);

    /** 全选时读取所有符合条件的文章标识、原分类和版本。 */
    List<DashboardSelectionVO> listSelection(@Param("filter") DashboardFilter filter);

    /** 计算直接归属各分类的篇数及其中星标篇数，包含未分类。 */
    List<DashboardGroup> countByCategory();

    /** 将非空列表中归属仍匹配的文章移到目标分类，返回实际匹配的数量。 */
    int moveArticles(@Param("articles") List<ArticleMoveDTO.Source> articles, @Param("targetId") Long targetId);

    /** 仅删除非空列表中标识和版本均匹配的文章，返回实际删除篇数。 */
    int deleteArticles(@Param("articles") List<ArticleDeleteDTO.Target> articles);
}
