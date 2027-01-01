package com.example.blog.article.service;

import java.util.Optional;

/** 根据当前发布快照提供站点地图，只列出访客可直接访问的稳定网址。 */
public interface SitemapService {
    /**
     * 获取站点地图 XML。单个文件无法容纳全部网址时，根文件改为分片索引。
     *
     * @param part 分片号，从 1 开始，null 表示根文件
     * @return 根文件或指定分片的 XML，不存在的分片返回空值
     */
    Optional<String> getSitemap(Integer part);
}
