package com.example.blog.article.service;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleDeleteDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.vo.ArticleNeighborsVO;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.ArticleRevisionSummaryVO;
import com.example.blog.article.vo.ArticleRevisionVO;
import com.example.blog.article.vo.ArticleSummaryVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.PublishedArticleVO;
import com.example.blog.common.exception.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 管理草稿和发布快照。内容、可见性及发布操作校验并递增版本，后台分类和星标独立更新。
 * 标识不存在或版本过期时抛出 {@link BusinessException}。
 */
public interface ArticleService {
    /** 使用非空标题新建私有草稿并返回首个版本，正文允许留空。 */
    ArticleVO createArticle(@NotNull @Valid ArticleCreateDTO dto);

    /** 同时移动一篇或多篇文章，离开隐藏分类时保留私密，原归属不符则整批回滚，不改正文版本及快照。 */
    void moveArticles(@NotNull @Valid ArticleMoveDTO dto);

    /** 设置指定文章的后台星标，不改变正文及修改时间。 */
    void setStarred(long id, boolean starred);

    /** 按文章标识和提交版本替换草稿并返回新版，不影响公开快照。 */
    ArticleVO updateArticle(long id, @NotNull @Valid ArticleUpdateDTO dto);

    /** 按当前版本设置私密状态并返回新版，已发布时立即生效，不改变快照内容或发布时间。 */
    ArticleVO setPrivacy(long id, long version, boolean privateArticle);

    /** 按标识和版本发布当前草稿，沿用已设置的可见性。空白正文抛出业务异常。 */
    ArticleVO publishArticle(long id, long version);

    /** 按标识和版本移除公开快照，返回保留的草稿。未发布时抛出业务异常。 */
    ArticleVO unpublishArticle(long id, long version);

    /** 按标识和版本永久删除草稿和对应快照。 */
    void deleteArticle(long id, long version);

    /** 按非空、互不重复的标识和版本永久删除文章及关联记录，任一项冲突均抛出业务异常并回滚。 */
    void deleteArticles(@NotNull @Valid ArticleDeleteDTO dto);

    /** 按标识读取后台草稿及其发布状态。 */
    ArticleVO getArticle(long id);

    /** 管理员按版本倒序浏览指定文章的历史和最新草稿，文章不存在时抛出业务异常。 */
    List<ArticleRevisionSummaryVO> listRevisions(long id);

    /** 读取指定文章某次保存的原文，文章或版本不存在时抛出业务异常。 */
    ArticleRevisionVO getRevision(long id, long version);

    /** 返回后台文章列表，最近操作的文章排在最前。 */
    List<ArticleSummaryVO> listArticles();

    /** 按当前登录身份读取快照。私密文章仅管理员与原投稿作者可读，无权、未发布和不存在均抛出文章不存在异常。 */
    PublishedArticleVO getPublishedArticle(long id);

    /** 以公开快照的时间和标识为边界，返回首页顺序中相邻的两篇文章，边界项可为空。 */
    ArticleNeighborsVO getNeighbors(PublishedArticleVO post);

    /**
     * 查询已发布的文章，按最近发布时间倒序。非法分页参数抛出业务异常。
     *
     * @param keyword 标题子串，忽略大小写，空白或 null 表示全部
     * @param page 页码，从 1 开始
     * @param pageSize 每页条数，范围为 1 至 100
     * @return 只包含已发布版本的分页结果
     */
    ArticlePageVO pagePublishedArticles(String keyword, int page, int pageSize);

    /**
     * 使用可选排序边界向前或向后翻页，缺失或失效时按原页码定位。
     *
     * @param keyword 发布标题子串，空白或 null 表示全部
     * @param page 目标页码，从 1 开始
     * @param pageSize 每页条数，范围为 1 至 100
     * @param cursor 上一页或下一页链接携带的游标，可为空
     * @return 同一数据库快照内的公开文章及总数
     * @throws BusinessException 页码或每页条数非法
     */
    ArticlePageVO pagePublishedArticles(String keyword, int page, int pageSize, String cursor);
}
