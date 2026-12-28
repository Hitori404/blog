package com.example.blog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 启动本地博客，配置及数据文件相对于工作目录解析。 */
@SpringBootApplication
public class BlogApplication {
    /** 将启动参数交给 Spring Boot，数据源或账户配置无效时终止启动。 */
    public static void main(String[] args) {
        SpringApplication.run(BlogApplication.class, args);
    }
}
