package com.example.blog.contribution.controller;

import com.example.blog.article.Markdown;
import com.example.blog.article.service.CategoryService;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.contribution.service.AuthorCategoryService;
import com.example.blog.contribution.service.AuthorService;
import com.example.blog.contribution.service.SubmissionService;
import com.example.blog.contribution.vo.SubmissionVO;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.security.Principal;
import java.util.List;

/** 账号管理、作者工作台和审核页面，访问权限由安全过滤器分别校验。 */
@Controller
@RequiredArgsConstructor
class ContributionPageController {
    private final AuthorService authors;
    private final AuthorCategoryService authorCategories;
    private final SubmissionService submissions;
    private final CategoryService categories;
    private final Markdown markdown;

    @ModelAttribute
    void site(Model model, @Value("${blog.name}") String name) {
        model.addAttribute("siteName", name);
    }

    @GetMapping("/admin/authors")
    String authors(Model model) {
        model.addAttribute("authors", authors.listAuthors());
        return "contribution/authors";
    }

    @GetMapping("/admin/reviews")
    String reviews(@RequestParam(defaultValue = "1") int page, Model model) {
        List<SubmissionVO> pending = submissions.listPending(page);
        model.addAttribute("page", page);
        model.addAttribute("review", true);
        model.addAttribute("items", pending);
        if (!pending.isEmpty()) {
            model.addAttribute("categories", categories.listCategories());
        }
        return "contribution/list";
    }

    @GetMapping("/admin/reviews/{id}")
    String review(@PathVariable long id, Model model) {
        SubmissionVO item = submissions.getPending(id);
        model.addAttribute("item", item);
        model.addAttribute("html", markdown.render(item.content()));
        model.addAttribute("categories", categories.listCategories());
        return "contribution/review";
    }

    @GetMapping("/author")
    String mine(Principal user, @RequestParam(defaultValue = "1") int page, Model model) {
        model.addAttribute("page", page);
        model.addAttribute("review", false);
        model.addAttribute("items", submissions.listOwn(user.getName(), page));
        addAuthorCategories(user, model);
        return "contribution/list";
    }

    @GetMapping("/author/editor")
    String editor(Principal user, @RequestParam(required = false) Long id, Model model) {
        model.addAttribute("item", id == null ? null : submissions.getOwn(user.getName(), id));
        addAuthorCategories(user, model);
        return "contribution/editor";
    }

    private void addAuthorCategories(Principal user, Model model) {
        if (authorCategories.canManage(user.getName())) {
            model.addAttribute("authorCategories", authorCategories.listCategories(user.getName()));
        }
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
