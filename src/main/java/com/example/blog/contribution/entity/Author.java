package com.example.blog.contribution.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 投稿账号。凭据摘要仅供认证，禁止作为响应或日志输出。 */
@Getter
@Setter
@TableName("blog_author")
public class Author {
    /** 只允许管理员指定的小写登录名。 */
    @TableId(type = IdType.INPUT)
    private String username;
    /** 公开署名。 */
    private String displayName;
    /** BCrypt 登录密码摘要。 */
    private String passwordHash;
    /** 是否允许登录和投稿。 */
    private Boolean enabled;
    /** 禁用时递增，防止重新启用后恢复旧会话。 */
    private Long sessionVersion;
    /** 随机投稿令牌的 SHA-256 摘要，未签发或已撤销时为空。 */
    private String tokenHash;
}
