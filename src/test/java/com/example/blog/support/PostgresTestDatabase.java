package com.example.blog.support;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.UUID;

/** 测试进程独享临时 PostgreSQL 16，不从环境变量或应用配置读取数据库地址。 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestDatabase {
    private static final EmbeddedPostgres SERVER = start();

    private static EmbeddedPostgres start() {
        try {
            return EmbeddedPostgres.builder()
                    .setPGStartupWait(Duration.ofSeconds(45))
                    .setServerConfig("listen_addresses", "127.0.0.1")
                    .setRegisterShutdownHook(true)
                    .start();
        } catch (IOException ex) {
            throw new UncheckedIOException("启动独立测试数据库失败", ex);
        }
    }

    /** 每次创建一个全新空库，数据库名称仅由进程内生成的 UUID 构成。 */
    public static DataSource create() {
        String name = "blog_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(SERVER.getPostgresDatabase()).execute("CREATE DATABASE " + name);
        return SERVER.getDatabase("postgres", name);
    }

    /** 为独立的 Spring 测试上下文提供空库，由 Flyway 初始化。 */
    @Bean
    HikariDataSource dataSource() {
        HikariConfig config = new HikariConfig();
        config.setDataSource(create());
        config.setMinimumIdle(1);
        config.setMaximumPoolSize(10);
        return new HikariDataSource(config);
    }
}
