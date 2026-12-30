package com.example.blog.contribution.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.example.blog.contribution.enums.SubmissionStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 独立保存作者原稿，待审期间保持正文不变。 */
@Getter
@Setter
@TableName("submission")
public class Submission {
    /** 数据库生成的投稿标识。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 由认证上下文提供的作者账号。 */
    private String username;
    /** 标题，最长 200 字符。 */
    private String title;
    /** 摘要，最长 500 字符。 */
    private String summary;
    /** Markdown 正文，最长 10 万字符。 */
    private String content;
    /** 当前审核状态。 */
    private SubmissionStatus status;
    /** 退回时的修改意见，其余状态为空。 */
    private String reason;
    /** 稿件版本，从 1 开始递增。 */
    private Long version;
    /** 最近操作的服务器本地时间。 */
    private LocalDateTime updatedAt;
    /** 可选的作者内唯一投稿标识。 */
    private String requestKey;
    /** 审核通过后创建的正式文章标识。 */
    private Long articleId;
    /** 送审时建议的分类标识，未指定时为空，不作为正式文章归属。 */
    private Long suggestedCategoryId;
}
