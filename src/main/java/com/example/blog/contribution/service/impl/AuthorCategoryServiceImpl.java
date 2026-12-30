package com.example.blog.contribution.service.impl;

import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.CategoryVO;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.common.exception.CommonErrorCode;
import com.example.blog.contribution.dto.AuthorCategoryMoveDTO;
import com.example.blog.contribution.dto.AuthorCategoryRenameDTO;
import com.example.blog.contribution.enums.ContributionErrorCode;
import com.example.blog.contribution.mapper.SubmissionMapper;
import com.example.blog.contribution.service.AuthorCategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/** 仅允许 codex 管理同名顶层目录的直属子分类，文章发布和分类公开仍由后台控制。 */
@Service
@RequiredArgsConstructor
public class AuthorCategoryServiceImpl implements AuthorCategoryService {
    private static final String CODEX = "codex";
    private final CategoryService categories;
    private final ArticleService articles;
    private final SubmissionMapper submissions;

    /** {@inheritDoc} */
    @Override
    public boolean canManage(String username) {
        return CODEX.equals(username);
    }

    /** {@inheritDoc} */
    @Override
    public List<CategoryVO> listCategories(String username) {
        requireAccess(username);
        List<CategoryVO> tree = categories.listCategories();
        return root(tree).map(parent -> tree.stream()
                .filter(item -> isChild(item, parent.id())).toList()).orElseGet(List::of);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public CategoryVO createCategory(String username, String name) {
        requireAccess(username);
        long parentId = lockRoot();
        return categories.createCategory(new CategoryCreateDTO(name, parentId));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long resolveCategory(String username, String name) {
        requireAccess(username);
        long parentId = lockRoot();
        // 等待父节点锁之后重新查询，同时送审同名新分类时复用先提交的节点。
        return categories.listCategories().stream()
                .filter(item -> isChild(item, parentId) && item.name().equals(name))
                .findFirst().orElseGet(() -> categories.createCategory(new CategoryCreateDTO(name, parentId))).id();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public CategoryVO renameCategory(String username, long id, AuthorCategoryRenameDTO dto) {
        lockChild(username, id);
        return categories.renameCategory(id, dto.name(), dto.version());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteCategory(String username, long id, long version) {
        // 文章创建和移动都会先锁目标分类，检查通过到删除之间不会有其他文章移入。
        lockChild(username, id);
        if (submissions.hasOtherArticles(id, username)) {
            throw new BusinessException(ContributionErrorCode.SHARED_CATEGORY);
        }
        categories.deleteCategory(id, version);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void moveArticle(String username, long submissionId, AuthorCategoryMoveDTO dto) {
        lockChild(username, dto.targetId());
        Long articleId = submissions.lockPublishedArticle(username, submissionId);
        if (articleId == null) {
            throw new BusinessException(ContributionErrorCode.MISSING);
        }
        ArticleMoveDTO.Source source = new ArticleMoveDTO.Source(articleId, dto.previousId());
        articles.moveArticles(new ArticleMoveDTO(List.of(source), dto.targetId()));
    }

    private void requireAccess(String username) {
        if (!canManage(username)) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
    }

    private Optional<CategoryVO> root(List<CategoryVO> tree) {
        return tree.stream().filter(item -> item.parentId() == null && CODEX.equals(item.name())).findFirst();
    }

    private boolean isChild(CategoryVO item, long parentId) {
        return item.parentId() != null && item.parentId() == parentId;
    }

    private long lockRoot() {
        return root(categories.lockBranch(CODEX, null))
                .orElseThrow(() -> new BusinessException(ContributionErrorCode.CATEGORY_ROOT_MISSING)).id();
    }

    private void lockChild(String username, long id) {
        requireAccess(username);
        // 遵循后台调整目录的加锁顺序，避免校验后子分类被移出授权范围。
        List<CategoryVO> tree = categories.lockBranch(CODEX, id);
        CategoryVO parent = root(tree).orElseThrow(() -> new BusinessException(ArticleErrorCode.CATEGORY_NOT_FOUND));
        if (tree.stream().noneMatch(item -> item.id() == id && isChild(item, parent.id()))) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_NOT_FOUND);
        }
    }
}
