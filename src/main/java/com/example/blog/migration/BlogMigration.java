package com.example.blog.migration;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** 独立离线迁移入口。仅在显式运行时访问 H2 副本，不启动博客、管理员初始化或示例导入。 */
@Slf4j
public final class BlogMigration {
    private static final String H2_SUFFIX = ".mv.db";
    private static final String DEFAULT_URL = "jdbc:postgresql://127.0.0.1:5432/blog";

    private BlogMigration() {
    }

    /**
     * 接受一个 init、import 或 verify 参数，连接信息来自环境变量。
     * init 执行版本化建表，import 只写空目标，verify 只读复核。失败以非零状态退出。
     */
    public static void main(String[] args) {
        try {
            if (args.length != 1) {
                throw new IllegalArgumentException("请指定 init、import 或 verify");
            }
            DataSource target = postgres();
            if ("init".equals(args[0])) {
                Flyway.configure().group(true).dataSource(target).load().migrate();
                log.info("PostgreSQL 结构初始化完成");
            } else {
                run(args[0], Path.of(required("BLOG_MIGRATION_SOURCE")), target);
                log.info("迁移命令成功，操作={}", args[0]);
            }
            return;
        } catch (SQLException ex) {
            // JDBC 异常可能包含带参数的整条批量 SQL、文章正文和凭据，不打印异常消息或堆栈。
            log.error("数据库操作失败，请核对连接、结构和约束，SQLState={}，错误码={}", ex.getSQLState(), ex.getErrorCode());
        } catch (IllegalArgumentException | IllegalStateException ex) {
            log.error("迁移中止，{}", ex.getMessage());
        } catch (IOException ex) {
            log.error("无法读取备份副本，请核对文件路径和权限");
        } catch (RuntimeException ex) {
            log.error("迁移中止，异常类型={}", ex.getClass().getSimpleName());
        }
        System.exit(1);
    }

    private static DataSource postgres() {
        String url = System.getenv().getOrDefault("BLOG_DB_URL", DEFAULT_URL);
        if (!url.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("BLOG_DB_URL 必须指向 PostgreSQL");
        }
        String username = System.getenv().getOrDefault("BLOG_DB_USERNAME", "blog");
        return new DriverManagerDataSource(url, username, required("BLOG_DB_PASSWORD"));
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少环境变量 " + key);
        }
        return value;
    }

    /** 源库只读打开，先识别结构，再连接目标。导入和逐列核对使用同一目标事务。 */
    static void run(String operation, Path backup, DataSource target) throws SQLException, IOException {
        boolean importing = "import".equals(operation);
        if (!importing && !"verify".equals(operation)) {
            throw new IllegalArgumentException("请指定 init、import 或 verify");
        }
        try (Connection source = openBackup(backup)) {
            boolean legacy = BackupTable.isLegacy(source);
            try (Connection destination = target.getConnection()) {
                if (!"PostgreSQL".equals(destination.getMetaData().getDatabaseProductName())) {
                    throw new IllegalArgumentException("目标必须为 PostgreSQL");
                }
                destination.setReadOnly(!importing);
                destination.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                destination.setAutoCommit(false);
                transferInTransaction(source, destination, legacy, importing);
            }
        }
    }

    private static void transferInTransaction(Connection source, Connection target, boolean legacy, boolean importing)
            throws SQLException {
        try {
            transfer(source, target, legacy, importing);
            target.commit();
        } catch (SQLException | RuntimeException failure) {
            try {
                target.rollback();
            } catch (SQLException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    private static Connection openBackup(Path backup) throws IOException, SQLException {
        if (!backup.isAbsolute() || !Files.isRegularFile(backup)) {
            throw new IllegalArgumentException("请提供已存在的 H2 备份文件绝对路径");
        }
        Path original = Path.of("data", "blog.mv.db");
        if (Files.exists(original) && Files.isSameFile(backup, original)) {
            throw new IllegalArgumentException("禁止直接使用当前博客数据文件，请先停写并复制备份");
        }
        String file = backup.toRealPath().toString();
        if (!file.endsWith(H2_SUFFIX) || file.contains(";")) {
            throw new IllegalArgumentException("备份文件须以 .mv.db 结尾且路径不能含分号");
        }
        String base = file.substring(0, file.length() - H2_SUFFIX.length());
        return DriverManager.getConnection("jdbc:h2:file:" + base
                + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r;TRACE_LEVEL_FILE=0", "sa", "");
    }

    private static void transfer(Connection source, Connection target, boolean legacy, boolean importing)
            throws SQLException {
        if (importing) {
            requireEmptyTarget(target);
            for (BackupTable table : BackupTable.values()) {
                table.copy(source, target, legacy);
            }
        }
        for (BackupTable table : BackupTable.values()) {
            table.verify(source, target, legacy);
            table.synchronizeIdentity(source, target, legacy, importing);
        }
    }

    /** 先排他锁定所有目标表再检查空库。活跃连接持有冲突锁时立即失败，避免与在线写入交错。 */
    private static void requireEmptyTarget(Connection target) throws SQLException {
        try (Statement statement = target.createStatement()) {
            statement.execute("""
                    LOCK TABLE article_category, article, published_article IN ACCESS EXCLUSIVE MODE NOWAIT
                    """);
            try (ResultSet result = statement.executeQuery("""
                    SELECT EXISTS(SELECT 1 FROM article_category)
                        OR EXISTS(SELECT 1 FROM article)
                        OR EXISTS(SELECT 1 FROM published_article)
                    """)) {
                result.next();
                if (result.getBoolean(1)) {
                    throw new IllegalStateException("目标业务表非空，请先使用 verify 核对，禁止覆盖已有数据");
                }
            }
        }
    }
}
