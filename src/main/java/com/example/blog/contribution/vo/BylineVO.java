package com.example.blog.contribution.vo;

/**
 * @param articleId 已公开的文章标识
 * @param displayName 公开署名
 */
public record BylineVO(long articleId, String displayName) {
    /** 取署名首个 Unicode 码点生成文字头像，不加载第三方图片。 */
    public String avatar() {
        return displayName.substring(0, displayName.offsetByCodePoints(0, 1));
    }
}
