package com.example.blog.article.service;

import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.example.blog.article.vo.CategoryVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** 后台分类管理。分类不存在、重名、形成循环或版本过期时抛出业务异常。 */
public interface CategoryService {
    /** 返回全部分类，供后台按父标识构建目录。 */
    List<CategoryVO> listCategories();

    /** 在指定父分类或顶层创建分类并返回初始版本。 */
    CategoryVO createCategory(@NotNull @Valid CategoryCreateDTO dto);

    /** 按标识和版本修改名称、父分类或公开状态，保留其下全部子分类及文章。 */
    CategoryVO updateCategory(long id, @NotNull @Valid CategoryUpdateDTO dto);

    /** 删除指定版本的末级分类，保留其中的文章。有子分类时拒绝删除。 */
    void deleteCategory(long id, long version);

    /** 在当前写事务中锁定目标分类，已失效时抛出业务异常，null 表示无归属。 */
    void lockCategory(Long id);
}
