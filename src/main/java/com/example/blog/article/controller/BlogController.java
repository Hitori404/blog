package com.example.blog.article.controller;

import com.example.blog.article.dto.DashboardQueryDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.service.DashboardService;
import com.example.blog.article.service.PublicCategoryService;
import com.example.blog.article.service.ReaderService;
import com.example.blog.article.vo.ArticlePageVO;
import com.example.blog.article.vo.PublicCategoryPageVO;
import com.example.blog.article.vo.PublishedArticleSummaryVO;
import com.example.blog.article.vo.ReaderPageVO;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.config.Administrator;
import com.example.blog.config.PublicSite;
import com.example.blog.contribution.service.SubmissionService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.security.Principal;
import java.util.List;

/** 视图入口。前台只使用授权的发布快照和公开分类，管理视图由 Spring Security 鉴权。 */
@Controller
@RequiredArgsConstructor
class BlogController {
    private final ArticleService articleService;
    private final CategoryService categoryService;
    private final PublicCategoryService publicCategoryService;
    private final DashboardService dashboardService;
    private final Administrator administrator;
    private final ReaderService readerService;
    private final SubmissionService submissions;
    private final PublicSite publicSite;

    @ModelAttribute
    void site(Model model, @Value("${blog.name}") String name,
              @Value("${blog.github-login}") String githubLogin,
              @Value("${blog.description}") String description) {
        model.addAttribute("siteName", name);
        model.addAttribute("githubLogin", githubLogin);
        model.addAttribute("description", description);
    }

    @GetMapping({"/", "/search"})
    String home(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "1") int page,
                @RequestParam(required = false) String cursor, Model model) {
        model.addAttribute("query", q.strip());
        loadCards(articleService.pagePublishedArticles(q.strip(), page, 9, cursor), model);
        if (q.isBlank()) {
            canonicalPage(model, "/", page);
        }
        return "index";
    }

    @GetMapping("/categories")
    String categories(Model model) {
        model.addAttribute("categories", publicCategoryService.listCategories());
        model.addAttribute("canonicalUrl", publicSite.url("/categories"));
        return "categories";
    }

    @GetMapping("/categories/{id}")
    String category(@PathVariable long id, @RequestParam(defaultValue = "1") int page, Model model) {
        PublicCategoryPageVO result = publicCategoryService.pageArticles(id, page);
        model.addAttribute("category", result.category());
        loadCards(result.posts(), model);
        canonicalPage(model, "/categories/" + id, result.posts().page());
        return "category";
    }

    /** 页码可稳定定位，游标则随发布快照变动，不写入规范网址。 */
    private void canonicalPage(Model model, String path, int page) {
        model.addAttribute("canonicalUrl", publicSite.url(page == 1 ? path : path + "?page=" + page));
    }

    private void loadCards(ArticlePageVO posts, Model model) {
        List<Long> ids = posts.items().stream().map(PublishedArticleSummaryVO::id).toList();
        model.addAttribute("posts", posts);
        model.addAttribute("postCategories", publicCategoryService.listArticleCategories(ids));
        model.addAttribute("bylines", submissions.bylines(ids));
    }

    @GetMapping("/archive")
    String archive(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) String cursor,
                   Model model) {
        model.addAttribute("posts", articleService.pagePublishedArticles("", page, 50, cursor));
        canonicalPage(model, "/archive", page);
        return "archive";
    }

    @GetMapping("/about")
    String about(Model model) {
        model.addAttribute("canonicalUrl", publicSite.url("/about"));
        return "about";
    }

    @GetMapping("/articles/{id}")
    String detail(@PathVariable long id, Model model, HttpServletResponse response) {
        ReaderPageVO page = readerService.getPage(id);
        if (page.post().privateArticle()) {
            response.setHeader("Cache-Control", "private, no-store");
            response.setHeader("X-Robots-Tag", "noindex, nofollow");
        } else {
            model.addAttribute("canonicalUrl", publicSite.articleUrl(id));
        }
        model.addAttribute("previousPost", page.neighbors().previous());
        model.addAttribute("nextPost", page.neighbors().next());
        model.addAttribute("post", page.post());
        model.addAttribute("byline", submissions.bylines(List.of(id)).get(id));
        model.addAttribute("postCategory", page.categoryPath().isEmpty() ? null : page.categoryPath().getLast());
        model.addAttribute("categoryPath", page.categoryPath());
        model.addAttribute("shelf", page.shelf());
        model.addAttribute("mentions", page.mentions());
        model.addAttribute("backlinks", page.backlinks());
        model.addAttribute("html", page.html());
        return "article";
    }

    @GetMapping("/admin/login")
    String login(Principal owner, Model model) {
        model.addAttribute("setup", administrator.needsSetup());
        if (owner == null) {
            return "admin/login";
        }
        return "admin".equals(owner.getName()) ? "redirect:/admin" : "redirect:/author";
    }

    @PostMapping("/admin/setup")
    String setup(@RequestParam String code, @RequestParam String password) throws IOException {
        if (!administrator.needsSetup()) {
            return "redirect:/admin/login";
        }
        return administrator.setup(code.strip(), password)
                ? "redirect:/admin/login?created" : "redirect:/admin/login?error";
    }

    @GetMapping("/admin")
    String dashboard(@Valid @ModelAttribute("filters") DashboardQueryDTO query, Model model) {
        model.addAttribute("categories", categoryService.listCategories());
        model.addAttribute("pendingCount", submissions.countPending());
        loadDashboard(query, model);
        return "admin/dashboard";
    }

    @GetMapping("/admin/rows")
    String dashboardRows(@Valid @ModelAttribute("filters") DashboardQueryDTO query, Model model) {
        loadDashboard(query, model);
        return "admin/dashboard :: rows";
    }

    private void loadDashboard(DashboardQueryDTO query, Model model) {
        model.addAttribute("drafts", dashboardService.pageArticles(query));
        model.addAttribute("counts", dashboardService.getCounts());
    }

    @GetMapping("/admin/editor")
    String editor(@RequestParam(required = false) Long id, Model model) {
        model.addAttribute("categories", categoryService.listCategories());
        model.addAttribute("article", id == null ? null : articleService.getArticle(id));
        return "admin/editor";
    }

    @ExceptionHandler(BusinessException.class)
    String failure(BusinessException ex, HttpServletResponse response, Model model) {
        int status = ex.getErrorCode().getHttpStatus().value();
        response.setStatus(status);
        model.addAttribute("status", status);
        model.addAttribute("reason", ex.getErrorCode().getMessage());
        return "error";
    }
}
