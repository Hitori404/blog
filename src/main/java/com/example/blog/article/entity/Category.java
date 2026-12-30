package com.example.blog.article.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 管理员的文章分类，父子关系与发布快照相互独立。 */
@Getter
@Setter
@TableName("article_category")
public class Category {
    /** 数据库生成的分类标识。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 父分类标识，顶层为 null。 */
    private Long parentId;

    /** 同级唯一的分类名称，最多 50 字符。 */
    private String name;

    /** 编辑分类时递增，初始为 1。 */
    private Long version;

    /** 是否允许访客浏览，默认关闭，生效时还要求全部上级分类公开。 */
    private boolean visible;
}
