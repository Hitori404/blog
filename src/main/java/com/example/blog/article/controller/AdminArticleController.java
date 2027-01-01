package com.example.blog.article.controller;

import com.example.blog.article.Markdown;
import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleDeleteDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticlePrivacyDTO;
import com.example.blog.article.dto.ArticleStarDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.dto.ArticleVersionDTO;
import com.example.blog.article.dto.DashboardQueryDTO;
import com.example.blog.article.dto.PreviewDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.DashboardService;
import com.example.blog.article.vo.ArticleRevisionSummaryVO;
import com.example.blog.article.vo.ArticleRevisionVO;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.article.vo.DashboardSelectionVO;
import com.example.blog.common.result.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 后台文章操作与批量选择。版本不匹配返回 409，目标不存在返回 404。 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminArticleController {
    private final ArticleService articleService;
    private final DashboardService dashboardService;
    private final Markdown markdown;

    /** 返回指定文章的版本号和保存时间，包括最新草稿，文章不存在时返回 404。 */
    @GetMapping("/articles/{id}/revisions")
    public Result<List<ArticleRevisionSummaryVO>> revisions(@PathVariable long id) {
        return Result.success(articleService.listRevisions(id));
    }

    /** 仅按需读取管理员选中的历史版本原文，版本不属于该文章时返回 404。 */
    @GetMapping("/articles/{id}/revisions/{version}")
    public Result<ArticleRevisionVO> revision(@PathVariable long id, @PathVariable long version) {
        return Result.success(articleService.getRevision(id, version));
    }

    /** 全选时跨页读取命中项的标识、原分类和版本，供批量移动或删除时校验。 */
    @GetMapping("/articles/selection")
    public Result<List<DashboardSelectionVO>> selection(@Valid @ModelAttribute DashboardQueryDTO query) {
        return Result.success(dashboardService.listSelection(query));
    }

    /** 保存带标题的新草稿，返回标识及初始版本。 */
    @PostMapping("/articles")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<ArticleVO> create(@Valid @RequestBody ArticleCreateDTO draft) {
        return Result.success(articleService.createArticle(draft));
    }

    /** 将选中的文章移到指定分类，原归属过期时整批返回 409。 */
    @PutMapping("/articles/category")
    public Result<Void> move(@Valid @RequestBody ArticleMoveDTO request) {
        articleService.moveArticles(request);
        return Result.success(null);
    }

    /** 设置文章的后台星标，重复设置相同状态时结果不变。 */
    @PutMapping("/articles/{id}/star")
    public Result<Void> star(@PathVariable long id, @Valid @RequestBody ArticleStarDTO request) {
        articleService.setStarred(id, request.starred());
        return Result.success(null);
    }

    /** 按版本完整更新指定草稿，返回最新草稿。 */
    @PutMapping("/articles/{id}")
    public Result<ArticleVO> update(@PathVariable long id, @Valid @RequestBody ArticleUpdateDTO draft) {
        return Result.success(articleService.updateArticle(id, draft));
    }

    /** 按管理员看到的版本更改发布范围，不替换已发布内容，版本过期时返回 409。 */
    @PutMapping("/articles/{id}/privacy")
    public Result<ArticleVO> privacy(@PathVariable long id, @Valid @RequestBody ArticlePrivacyDTO request) {
        return Result.success(articleService.setPrivacy(id, request.version(), request.privateArticle()));
    }

    /** 发布已保存的非空正文，保留文章当前的阅读范围。 */
    @PostMapping("/articles/{id}/publish")
    public Result<ArticleVO> publish(@PathVariable long id, @Valid @RequestBody ArticleVersionDTO request) {
        return Result.success(articleService.publishArticle(id, request.version()));
    }

    /** 撤回公开内容，返回保留的草稿。 */
    @PostMapping("/articles/{id}/unpublish")
    public Result<ArticleVO> unpublish(@PathVariable long id, @Valid @RequestBody ArticleVersionDTO request) {
        return Result.success(articleService.unpublishArticle(id, request.version()));
    }

    /** 永久删除指定版本及其快照。 */
    @DeleteMapping("/articles/{id}")
    public Result<Void> delete(@PathVariable long id, @Valid @RequestBody ArticleVersionDTO request) {
        articleService.deleteArticle(id, request.version());
        return Result.success(null);
    }

    /** 永久删除选中的文章，任一文章消失或版本过期时整批返回 409。 */
    @DeleteMapping("/articles/batch")
    public Result<Void> deleteBatch(@Valid @RequestBody ArticleDeleteDTO request) {
        articleService.deleteArticles(request);
        return Result.success(null);
    }

    /** 使用与访客页相同的渲染器，返回预览 HTML，不持久化正文。 */
    @PostMapping("/preview")
    public Result<String> preview(@Valid @RequestBody PreviewDTO request) {
        return Result.success(markdown.render(request.content()));
    }
}
