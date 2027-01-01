package com.example.blog.article.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 每篇文章至多保留一份当前可见的完整快照。 */
@Getter
@Setter
@TableName("published_article")
public class PublishedArticle {
    /** 与草稿共用标识，重发时保持文章链接不变。 */
    @TableId(type = IdType.INPUT)
    private Long articleId;

    /** 发布时的非空标题。 */
    private String title;

    /** 发布时的摘要，无摘要时为空字符串。 */
    private String summary;

    /** 发布时的非空 Markdown 正文。 */
    private String content;

    /** 此次发布对应的草稿版本号。 */
    private Long version;

    /** 此次发布的服务端本地时间。 */
    private LocalDateTime publishedAt;

    /** 只在授权详情查询时从文章表获取，不随快照重复存储。 */
    @TableField(exist = false)
    private boolean privateArticle;
}
