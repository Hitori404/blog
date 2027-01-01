package com.example.blog.article.controller;

import com.example.blog.article.service.SitemapService;
import com.example.blog.config.PublicSite;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** 匿名抓取入口，按爬虫协议直接返回纯文本或 XML。 */
@RestController
@RequiredArgsConstructor
class SearchIndexController {
    private final PublicSite site;
    private final SitemapService sitemaps;

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    String robots() {
        return "User-agent: *\nAllow: /\n\nSitemap: " + site.url("/sitemap.xml") + "\n";
    }

    @GetMapping(value = {"/sitemap.xml", "/sitemap-{part:[1-9][0-9]*}.xml"},
            produces = MediaType.APPLICATION_XML_VALUE + ";charset=UTF-8")
    ResponseEntity<String> sitemap(@PathVariable(required = false) Integer part) {
        return ResponseEntity.of(sitemaps.getSitemap(part));
    }
}
