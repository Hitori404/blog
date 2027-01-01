package com.example.blog.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;

/** 统一生成对外公布的绝对网址，避免旧 IP 或请求中的 Host 改变规范域名。 */
@Component
public class PublicSite {
    private final String origin;

    /** 接受带或不带末尾斜杠的 HTTP(S) 站点根地址，地址含凭据、子路径或参数时拒绝启动。 */
    public PublicSite(@Value("${blog.public-url}") URI root) {
        if (!("https".equalsIgnoreCase(root.getScheme()) || "http".equalsIgnoreCase(root.getScheme()))
                || root.getHost() == null || root.getUserInfo() != null
                || !("".equals(root.getRawPath()) || "/".equals(root.getRawPath()))
                || root.getRawQuery() != null || root.getRawFragment() != null) {
            throw new IllegalArgumentException("blog.public-url 必须是 HTTP 或 HTTPS 站点根地址");
        }
        origin = root.getScheme() + "://" + root.getRawAuthority();
    }

    /** 将应用生成的、以斜杠开头的站内路径拼接为绝对网址。 */
    public String url(String path) {
        return origin + path;
    }

    /** 按已发布文章的标识生成详情页网址，供阅读页和站点地图共用。 */
    public String articleUrl(long id) {
        return url("/articles/" + id);
    }
}
