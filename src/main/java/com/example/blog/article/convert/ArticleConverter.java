package com.example.blog.article.convert;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.entity.Article;
import com.example.blog.article.entity.PublishedArticle;
import com.example.blog.article.vo.ArticleLinkVO;
import com.example.blog.article.vo.ArticleSummaryVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.PublishedArticleSummaryVO;
import com.example.blog.article.vo.PublishedArticleVO;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

import java.util.List;

/** 在请求、持久化对象和视图之间转换，后台整理信息不进入发布快照。 */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ArticleConverter {
    /** 创建草稿时保留 Markdown 的换行与缩进。 */
    @BeanMapping(ignoreByDefault = true)
    @Mapping(target = "title", source = "title")
    @Mapping(target = "summary", defaultValue = "")
    @Mapping(target = "content", defaultValue = "")
    @Mapping(target = "categoryId", source = "categoryId")
    @Mapping(target = "privateArticle", defaultValue = "false")
    Article toEntity(ArticleCreateDTO dto);

    /** 完整替换草稿时将缺省正文和摘要清空，版本只能用于更新条件。 */
    @BeanMapping(ignoreByDefault = true)
    @Mapping(target = "title", source = "title")
    @Mapping(target = "summary", defaultValue = "")
    @Mapping(target = "content", defaultValue = "")
    Article toEntity(ArticleUpdateDTO dto);

    /** 从已取得新版本的草稿生成快照，发布时间与版本变更时间一致。 */
    @Mapping(target = "articleId", source = "id")
    @Mapping(target = "publishedAt", source = "updatedAt")
    PublishedArticle toSnapshot(Article draft);

    /** 草稿和发布状态转换为编辑页数据。 */
    ArticleVO toVO(Article draft);

    /** 后台列表不返回 Markdown 正文。 */
    ArticleSummaryVO toSummaryVO(Article draft);

    /** 保留查询结果的顺序，生成后台列表。 */
    List<ArticleSummaryVO> toSummaryVOList(List<Article> drafts);

    /** 将获准阅读的快照转换为文章详情，去掉版本号。 */
    @Mapping(target = "id", source = "articleId")
    PublishedArticleVO toPublishedVO(PublishedArticle snapshot);

    /** 为引用来源提取已发布的标识、标题和摘要，不向页面传递引用来源的正文。 */
    @Mapping(target = "id", source = "articleId")
    ArticleLinkVO toLinkVO(PublishedArticle snapshot);

    /** 从已鉴权的详情提取当前请求中的引用来源，私密来源不得写入公共索引。 */
    ArticleLinkVO toLinkVO(PublishedArticleVO post);

    /** 公开列表只包含快照的标题、摘要、标识和发布时间。 */
    @Mapping(target = "id", source = "articleId")
    PublishedArticleSummaryVO toPublishedSummaryVO(PublishedArticle snapshot);

    /** 将快照转换为公开列表，保持分页结果顺序。 */
    List<PublishedArticleSummaryVO> toPublishedSummaryVOList(List<PublishedArticle> snapshots);
}
