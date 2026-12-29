package com.example.blog.article.convert;

import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.entity.Category;
import com.example.blog.article.vo.CategoryVO;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

import java.util.List;

/** 后台分类的表单和视图转换。 */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface CategoryConverter {
    /** 创建分类时由数据库分配标识，初始版本固定为 1。 */
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "version", constant = "1L")
    Category toEntity(CategoryCreateDTO dto);

    /** 返回后台可见的分类信息。 */
    CategoryVO toVO(Category category);

    /** 保持同级节点的查询顺序。 */
    List<CategoryVO> toVOList(List<Category> categories);
}
