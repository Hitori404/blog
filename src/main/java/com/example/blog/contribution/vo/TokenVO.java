package com.example.blog.contribution.vo;

/** @param token 仅签发时返回一次的投稿令牌 */
public record TokenVO(String token) {
    /** 禁止记录明文令牌。 */
    @Override
    public String toString() {
        return "TokenVO[已隐藏]";
    }
}
