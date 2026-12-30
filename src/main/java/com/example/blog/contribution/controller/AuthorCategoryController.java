package com.example.blog.contribution.controller;

import com.example.blog.article.vo.CategoryVO;
import com.example.blog.common.result.Result;
import com.example.blog.contribution.dto.AuthorCategoryCreateDTO;
import com.example.blog.contribution.dto.AuthorCategoryMoveDTO;
import com.example.blog.contribution.dto.AuthorCategoryRenameDTO;
import com.example.blog.contribution.service.AuthorCategoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;

/** 作者分类操作只接收分类名、版本和必要标识，身份始终来自登录会话或投稿令牌。 */
@RestController
@RequestMapping("/api/author")
@RequiredArgsConstructor
public class AuthorCategoryController {
    private final AuthorCategoryService categories;

    /** 获取本人可管理的直属子分类。 */
    @GetMapping("/categories")
    public Result<List<CategoryVO>> list(Principal user) {
        return Result.success(categories.listCategories(user.getName()));
    }

    /** 在授权目录创建一个私有子分类，重名时返回 409。 */
    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<CategoryVO> create(Principal user, @Valid @RequestBody AuthorCategoryCreateDTO dto) {
        return Result.success(categories.createCategory(user.getName(), dto.name()));
    }

    /** 按分类标识和版本改名，不接受父节点或公开状态。 */
    @PutMapping("/categories/{id}")
    public Result<CategoryVO> rename(Principal user, @PathVariable long id,
                                     @Valid @RequestBody AuthorCategoryRenameDTO dto) {
        return Result.success(categories.renameCategory(user.getName(), id, dto));
    }

    /** 按版本删除末级分类，有他人文章或子分类时返回 409。 */
    @DeleteMapping("/categories/{id}")
    public Result<Void> delete(Principal user, @PathVariable long id, @RequestParam long version) {
        categories.deleteCategory(user.getName(), id, version);
        return Result.success(null);
    }

    /** 修改本人已发布稿件的文章分类，原分类不匹配时返回 409。 */
    @PutMapping("/submissions/{id}/category")
    public Result<Void> move(Principal user, @PathVariable long id, @Valid @RequestBody AuthorCategoryMoveDTO dto) {
        categories.moveArticle(user.getName(), id, dto);
        return Result.success(null);
    }
}
