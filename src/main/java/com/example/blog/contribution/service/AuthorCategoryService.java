package com.example.blog.contribution.service;

import com.example.blog.article.vo.CategoryVO;
import com.example.blog.contribution.dto.AuthorCategoryMoveDTO;
import com.example.blog.contribution.dto.AuthorCategoryRenameDTO;

import java.util.List;

/** 投稿分类仅向指定登录账号开放，越权返回 403，分支外的分类不可见。 */
public interface AuthorCategoryService {
    /** 判断认证账号是否有权管理投稿分类，不能用公开署名代替。 */
    boolean canManage(String username);

    /** 只返回授权根节点的直属分类，不存在时返回空列表。 */
    List<CategoryVO> listCategories(String username);

    /** 新建私有直属子分类，名称已存在时拒绝重复创建。 */
    CategoryVO createCategory(String username, String name);

    /** 在送审事务内按名称查找或新建私有子分类，返回建议分类标识。 */
    long resolveCategory(String username, String name);

    /** 仅改名，保留父节点和公开状态，版本不匹配时拒绝修改。 */
    CategoryVO renameCategory(String username, long id, AuthorCategoryRenameDTO dto);

    /** 删除指定版本的末级分类，保留本人文章，含他人文章时拒绝。 */
    void deleteCategory(String username, long id, long version);

    /** 仅移动本人已发布稿件对应的文章，原归属变化时拒绝覆盖。 */
    void moveArticle(String username, long submissionId, AuthorCategoryMoveDTO dto);
}
