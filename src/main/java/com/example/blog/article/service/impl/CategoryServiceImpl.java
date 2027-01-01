package com.example.blog.article.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.blog.article.cache.ArticleCache;
import com.example.blog.article.convert.CategoryConverter;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.example.blog.article.entity.Category;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.mapper.CategoryMapper;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.CategoryVO;
import com.example.blog.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 通过父节点行锁和分类版本保护后台目录，同级重名由数据库唯一约束仲裁。 */
@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class CategoryServiceImpl implements CategoryService {
    private final CategoryMapper categoryMapper;
    private final CategoryConverter converter;
    private final ArticleCache articleCache;

    /** {@inheritDoc} */
    @Override
    public List<CategoryVO> listCategories() {
        return converter.toVOList(categoryMapper.selectList(Wrappers.<Category>lambdaQuery()
                .orderByAsc(Category::getName, Category::getId)));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<CategoryVO> lockBranch(String rootName, Long childId) {
        return converter.toVOList(categoryMapper.lockBranch(rootName, childId));
    }

    /** {@inheritDoc} 仅更新名称和版本，不改变父子关系，无需锁定其他分支。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public CategoryVO renameCategory(long id, String name, long version) {
        return saveCategory(id, version, Wrappers.<Category>lambdaUpdate().set(Category::getName, name));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public CategoryVO createCategory(CategoryCreateDTO dto) {
        lockCategory(dto.parentId());
        Category category = converter.toEntity(dto);
        try {
            categoryMapper.insert(category);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ArticleErrorCode.DUPLICATE_CATEGORY, ex);
        }
        articleCache.countsChanged();
        log.info("已创建文章分类，categoryId={}", category.getId());
        return converter.toVO(category);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public CategoryVO updateCategory(long id, CategoryUpdateDTO dto) {
        Map<Long, Category> tree = new HashMap<>();
        for (Category node : categoryMapper.lockTree()) {
            tree.put(node.getId(), node);
        }
        Category current = requireCategory(tree, id);
        if (!current.getVersion().equals(dto.version())) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_CONFLICT);
        }
        // 在同一个加锁视图内逐级向上检查。只比较直接父节点会漏掉移动到孙节点的情形。
        Long ancestor = dto.parentId();
        while (ancestor != null) {
            if (ancestor == id) {
                throw new BusinessException(ArticleErrorCode.CATEGORY_CYCLE);
            }
            ancestor = requireCategory(tree, ancestor).getParentId();
        }
        boolean moving = !Objects.equals(current.getParentId(), dto.parentId());
        if (moving) {
            categoryMapper.retainPrivacy(id);
        }
        if (moving || (dto.visible() != null && dto.visible() != current.isVisible())) {
            articleCache.visibilityChanged();
        }
        return saveCategory(id, dto.version(), Wrappers.<Category>lambdaUpdate()
                .set(Category::getName, dto.name()).set(Category::getParentId, dto.parentId())
                .set(dto.visible() != null, Category::isVisible, dto.visible()));
    }

    private CategoryVO saveCategory(long id, long version, LambdaUpdateWrapper<Category> changes) {
        try {
            int affected = categoryMapper.update(changes.eq(Category::getId, id)
                    .eq(Category::getVersion, version).set(Category::getVersion, version + 1));
            if (affected != 1) {
                throw new BusinessException(ArticleErrorCode.CATEGORY_CONFLICT);
            }
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ArticleErrorCode.DUPLICATE_CATEGORY, ex);
        }
        articleCache.countsChanged();
        log.info("已更新文章分类，categoryId={}", id);
        return converter.toVO(categoryMapper.selectById(id));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteCategory(long id, long version) {
        lockCategory(id);
        if (categoryMapper.exists(Wrappers.<Category>lambdaQuery().eq(Category::getParentId, id))) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_HAS_CHILDREN);
        }
        // 必须先保留原分类带来的限制，随后外键才可将归属置空。版本不符时随删除一起回滚。
        categoryMapper.retainPrivacy(id);
        int affected = categoryMapper.delete(Wrappers.<Category>lambdaQuery()
                .eq(Category::getId, id).eq(Category::getVersion, version));
        if (affected != 1) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_CONFLICT);
        }
        articleCache.countsChanged();
        articleCache.visibilityChanged();
        log.info("已删除文章分类，categoryId={}", id);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockCategory(Long id) {
        if (id != null && categoryMapper.lockById(id) == null) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_NOT_FOUND);
        }
    }

    private Category requireCategory(Map<Long, Category> tree, long id) {
        Category category = tree.get(id);
        if (category == null) {
            throw new BusinessException(ArticleErrorCode.CATEGORY_NOT_FOUND);
        }
        return category;
    }
}
