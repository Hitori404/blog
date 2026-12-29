package com.example.blog.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.article.entity.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 后台文章分类的持久化与行锁。 */
@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
    /** 锁定目标分类直到事务结束，分类不存在时返回 null。 */
    Long lockById(@Param("id") long id);

    /** 按标识顺序锁定现有节点，供更改父子关系前检查祖先链。 */
    List<Category> lockTree();
}
