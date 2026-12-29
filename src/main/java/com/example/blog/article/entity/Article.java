package com.example.blog.article.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 文章草稿及后台查询时附带的发布状态。 */
@Getter
@Setter
@TableName("article")
public class Article {
    /** 数据库生成的文章标识。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 非空草稿标题，最长 200 字符。 */
    private String title;

    /** 草稿摘要，无摘要时为空字符串。 */
    private String summary;

    /** 草稿 Markdown 正文，最长 100000 字符。 */
    private String content;

    /** 乐观锁版本，创建时为 1。 */
    private Long version;

    /** 创建时间，使用服务端本地时间。 */
    private LocalDateTime createdAt;

    /** 最近保存、发布或撤回时间。 */
    private LocalDateTime updatedAt;

    /** 仅在后台展示的分类，null 表示未分类。 */
    private Long categoryId;

    /** 后台星标，局部更新时 null 表示保留原值。 */
    private Boolean starred;

    /** 公开快照的发布时间，未发布时为 null。 */
    @TableField(exist = false)
    private LocalDateTime publishedAt;

    /** 是否存在公开快照。 */
    @TableField(exist = false)
    private boolean published;

    /** 是否存在发布后保存的新版本。 */
    @TableField(exist = false)
    private boolean modified;
}
