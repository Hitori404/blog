package com.example.blog.article.controller;

import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.CategoryVO;
import com.example.blog.common.result.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 管理员的目录写入接口，不存在返回 404，重名、版本或层级冲突返回 409。 */
@RestController
@RequestMapping("/api/admin/categories")
@RequiredArgsConstructor
public class AdminCategoryController {
    private final CategoryService categoryService;

    /** 用非空名称创建分类，可指定上级分类，返回新节点。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<CategoryVO> create(@Valid @RequestBody CategoryCreateDTO request) {
        return Result.success(categoryService.createCategory(request));
    }

    /** 按标识和版本修改分类名称、层级或公开状态，返回新版本。 */
    @PutMapping("/{id}")
    public Result<CategoryVO> update(@PathVariable long id, @Valid @RequestBody CategoryUpdateDTO request) {
        return Result.success(categoryService.updateCategory(id, request));
    }

    /** 按版本删除末级分类，所属文章回到未分类。 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id, @RequestParam long version) {
        categoryService.deleteCategory(id, version);
        return Result.success(null);
    }
}
