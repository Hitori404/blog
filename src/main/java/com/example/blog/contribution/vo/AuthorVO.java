package com.example.blog.contribution.vo;

/**
 * @param username 登录名
 * @param displayName 公开署名
 * @param enabled 是否启用
 * @param hasToken 是否已签发投稿令牌
 */
public record AuthorVO(String username, String displayName, boolean enabled, boolean hasToken) {
}
