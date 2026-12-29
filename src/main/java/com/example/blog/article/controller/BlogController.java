package com.example.blog.article.controller;

import com.example.blog.article.Markdown;
import com.example.blog.article.cache.ArticleCache;
import com.example.blog.article.dto.DashboardQueryDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.service.DashboardService;
import com.example.blog.article.vo.PublishedArticleVO;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.config.Administrator;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;

import java.io.IOException;
import java.security.Principal;

/** 视图入口。前台查询仅调用已发布快照接口，管理视图由 Spring Security 鉴权。 */
@Controller
@RequiredArgsConstructor
class BlogController {
    private final ArticleService articleService;
    private final CategoryService categoryService;
    private final DashboardService dashboardService;
    private final Administrator administrator;
    private final Markdown markdown;
    private final ArticleCache articleCache;

    @ModelAttribute
    void site(Model model, @Value("${blog.name}") String name,
              @Value("${blog.description}") String description) {
        model.addAttribute("siteName", name);
        model.addAttribute("description", description);
    }

    @GetMapping({"/", "/search"})
    String home(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "1") int page,
                @RequestParam(required = false) String cursor, Model model) {
        model.addAttribute("query", q.strip());
        model.addAttribute("posts", articleService.pagePublishedArticles(q.strip(), page, 9, cursor));
        return "index";
    }

    @GetMapping("/archive")
    String archive(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) String cursor,
                   Model model) {
        model.addAttribute("posts", articleService.pagePublishedArticles("", page, 50, cursor));
        return "archive";
    }

    @GetMapping("/about")
    String about() {
        return "about";
    }

    @GetMapping("/articles/{id}")
    String detail(@PathVariable long id, Model model) {
        PublishedArticleVO post = articleService.getPublishedArticle(id);
        model.addAttribute("post", post);
        model.addAttribute("html", articleCache.render(post, markdown::render));
        return "article";
    }

    @GetMapping("/admin/login")
    String login(Principal owner, Model model) {
        model.addAttribute("setup", administrator.needsSetup());
        return owner == null ? "admin/login" : "redirect:/admin";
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
