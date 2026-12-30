package com.example.blog.article.service;

import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.example.blog.article.vo.CategoryVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 后台分类管理。分类不存在、重名、形成循环或版本过期时抛出业务异常。 */
public interface CategoryService {
    /** 返回全部分类，供后台按父标识构建目录。 */
    List<CategoryVO> listCategories();

    /** 在当前事务锁定同名顶层分类和可选直属子分类，只返回匹配的节点，调用方须检查归属。 */
    List<CategoryVO> lockBranch(String rootName, Long childId);

    /** 仅按版本改名，不变更分类位置及公开状态，重名或版本过期时拒绝。 */
    CategoryVO renameCategory(long id, @NotBlank @Size(max = 50) String name, @Positive long version);

    /** 在指定父分类或顶层创建分类并返回初始版本。 */
    CategoryVO createCategory(@NotNull @Valid CategoryCreateDTO dto);

    /** 按标识和版本修改名称、父分类或公开状态，保留其下全部子分类及文章。 */
    CategoryVO updateCategory(long id, @NotNull @Valid CategoryUpdateDTO dto);

    /** 删除指定版本的末级分类，保留其中的文章。有子分类时拒绝删除。 */
    void deleteCategory(long id, long version);

    /** 在当前写事务中锁定目标分类，已失效时抛出业务异常，null 表示无归属。 */
    void lockCategory(Long id);
}
