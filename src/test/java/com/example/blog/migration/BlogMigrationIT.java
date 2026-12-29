package com.example.blog.migration;

import com.example.blog.support.PostgresTestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** 用临时 H2 文件和独立 PostgreSQL 库验证迁移，覆盖数据库实际提交、校验和失败回滚。 */
class BlogMigrationIT {
    @TempDir
    Path directory;

    private DataSource target;
    private Path backup;
    private JdbcTemplate postgres;
    private JdbcTemplate h2;

    @BeforeEach
    void prepareDatabases() throws Exception {
        backup = directory.resolve("copy.mv.db");
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:file:" + directory.resolve("copy"), "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        h2 = new JdbcTemplate(source);
        target = PostgresTestDatabase.create();
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__blog.sql")).execute(target);
        postgres = new JdbcTemplate(target);
    }

    @Test
    @DisplayName("父分类晚于子分类创建，独立快照、长正文及删除后的自增高水位均保留，源文件不变")
    void transferCurrentBackup() throws Exception {
        h2.update("INSERT INTO article_category(id, name, version) VALUES (22, '父', 2)");
        h2.update("INSERT INTO article_category(id, parent_id, name) VALUES (3, 22, '子')");
        h2.execute("ALTER TABLE article_category ALTER COLUMN id RESTART WITH 63");
        h2.execute("ALTER TABLE article ALTER COLUMN id RESTART WITH 101");
        String content = "# 仅草稿\r\n" + "字".repeat(99_900) + "🎸";
        insertArticle(content);
        h2.update("UPDATE article SET starred = TRUE, category_id = 3 WHERE id = 57");
        byte[] original = Files.readAllBytes(backup);

        BlogMigration.run("import", backup, target);
        BlogMigration.run("verify", backup, target);

        assertThat(Files.readAllBytes(backup)).isEqualTo(original);
        assertThat(postgres.queryForObject("SELECT content FROM article", String.class)).isEqualTo(content);
        assertThat(postgres.queryForObject("SELECT content FROM published_article", String.class)).isEqualTo("公开正文");
        assertThat(postgres.queryForObject("SELECT updated_at FROM article", LocalDateTime.class))
                .isEqualTo(LocalDateTime.parse("2025-02-03T10:00:00.123456"));
        assertThat(postgres.queryForObject("SELECT parent_id FROM article_category WHERE id = 3", Long.class))
                .isEqualTo(22L);
        assertThat(postgres.queryForObject("SELECT category_id FROM article WHERE starred", Long.class)).isEqualTo(3L);
        assertThat(postgres.queryForObject("SELECT nextval('article_id_seq')", Long.class)).isEqualTo(101L);
        assertThat(postgres.queryForObject("SELECT nextval('article_category_id_seq')", Long.class)).isEqualTo(63L);
    }

    @Test
    @DisplayName("旧库无分类和星标，迁移后保留原始文章链接和公开版本")
    void transferPreCategoryBackup() throws Exception {
        h2.execute("ALTER TABLE article DROP COLUMN category_id");
        h2.execute("ALTER TABLE article DROP COLUMN starred");
        h2.execute("DROP TABLE article_category");
        insertArticle("草稿正文");

        BlogMigration.run("import", backup, target);

        assertThat(postgres.queryForObject(
                "SELECT id FROM article WHERE category_id IS NULL AND NOT starred AND version = 3", Long.class))
                .isEqualTo(57L);
        assertThat(postgres.queryForObject(
                "SELECT article_id FROM published_article WHERE version = 2", Long.class)).isEqualTo(57L);
        assertThat(postgres.queryForObject("SELECT nextval('article_id_seq')", Long.class)).isEqualTo(58L);
        assertThat(postgres.queryForObject("SELECT nextval('article_category_id_seq')", Long.class)).isEqualTo(1L);
    }

    @Test
    @DisplayName("空库可验证，批量导入跨越两批并保留尾部草稿，目标多余记录也能发现")
    void importMultipleBatches() throws Exception {
        BlogMigration.run("import", backup, target);
        BlogMigration.run("verify", backup, target);
        h2.update("""
                INSERT INTO article(title, summary, content, version, created_at, updated_at)
                SELECT '标题' || x, '', '正文' || x, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                FROM system_range(1, 101)
                """);
        BlogMigration.run("import", backup, target);
        assertThat(postgres.queryForObject("SELECT count(*) FROM article", Long.class)).isEqualTo(101L);
        assertThat(postgres.queryForObject("SELECT content FROM article WHERE id = 101", String.class))
                .isEqualTo("正文101");
        assertThat(postgres.queryForObject("SELECT count(*) FROM published_article", Long.class)).isZero();
        postgres.update("INSERT INTO article_category(name) VALUES ('额外分类')");
        assertThatThrownBy(() -> BlogMigration.run("verify", backup, target))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("多余记录");
    }

    @Test
    @DisplayName("目标表已有写事务时立即停止导入，避免等待和覆盖")
    void rejectConcurrentWriter() throws Exception {
        insertArticle("草稿");
        try (Connection writer = target.getConnection(); Statement change = writer.createStatement()) {
            writer.setAutoCommit(false);
            change.executeUpdate("INSERT INTO article_category(name) VALUES ('正在创建')");
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                assertThatThrownBy(() -> BlogMigration.run("import", backup, target))
                        .isInstanceOfSatisfying(SQLException.class, error ->
                                assertThat(error.getSQLState()).isEqualTo("55P03"));
            });
            writer.rollback();
        }
        assertThat(postgres.queryForObject("SELECT count(*) FROM article", Long.class)).isZero();
    }

    @Test
    @DisplayName("缺失文件不能新建，部分升级的源库不得静默丢列")
    void rejectMissingOrPartialBackup() {
        Path missing = directory.resolve("missing.mv.db");
        assertThatThrownBy(() -> BlogMigration.run("import", missing, target))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(missing).doesNotExist();
        h2.execute("ALTER TABLE article DROP COLUMN starred");
        assertThatThrownBy(() -> BlogMigration.run("import", backup, target))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(postgres.queryForObject("SELECT count(*) FROM article", Long.class)).isZero();
    }

    @Test
    @DisplayName("发布快照导入报错时回滚前两张表，修复目标约束后可重试，禁止覆盖非空库")
    void rollbackAndRetryWithEmptyTarget() throws Exception {
        h2.update("INSERT INTO article_category(name) VALUES ('分类')");
        insertArticle("未发布内容");
        postgres.execute("ALTER TABLE published_article ADD CONSTRAINT simulation CHECK (article_id <> 57)");

        assertThatThrownBy(() -> BlogMigration.run("import", backup, target)).isInstanceOf(SQLException.class);
        assertThat(postgres.queryForObject("SELECT count(*) FROM article", Long.class)).isZero();
        assertThat(postgres.queryForObject("SELECT count(*) FROM article_category", Long.class)).isZero();
        postgres.execute("ALTER TABLE published_article DROP CONSTRAINT simulation");
        BlogMigration.run("import", backup, target);
        assertThatThrownBy(() -> BlogMigration.run("import", backup, target))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("非空");
        BlogMigration.run("verify", backup, target);
    }

    @Test
    @DisplayName("目标库静默改写内容时提交前校验失败，独立复核也能发现等行数的变化且不泄露内容")
    void detectFieldMismatch() throws Exception {
        insertArticle("私有内容");
        h2.execute("ALTER TABLE article_category ALTER COLUMN id RESTART WITH 150");
        postgres.execute("""
                CREATE FUNCTION change_title() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN NEW.title := '错误值'; RETURN NEW; END; $$
                """);
        postgres.execute("""
                CREATE TRIGGER rewrite_title BEFORE INSERT ON article
                FOR EACH ROW EXECUTE FUNCTION change_title()
                """);
        assertThatThrownBy(() -> BlogMigration.run("import", backup, target))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("title").hasMessageNotContaining("错误值");
        assertThat(postgres.queryForObject("SELECT count(*) FROM article", Long.class)).isZero();
        assertThat(postgres.queryForObject("SELECT last_value FROM article_category_id_seq", Long.class))
                .isEqualTo(1L);
        postgres.execute("DROP TRIGGER rewrite_title ON article");
        BlogMigration.run("import", backup, target);
        postgres.update("UPDATE article SET content = '变更' WHERE id = 57");
        assertThatThrownBy(() -> BlogMigration.run("verify", backup, target))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("content")
                .hasMessageNotContaining("私有内容");
        assertThat(postgres.queryForObject("SELECT content FROM article", String.class)).isEqualTo("变更");
    }

    private void insertArticle(String content) {
        h2.update("""
                INSERT INTO article(id, title, summary, content, version, created_at, updated_at)
                VALUES (57, '新草稿', '私有摘要', ?, 3, '2025-02-01 10:00:00', '2025-02-03 10:00:00.123456')
                """, content);
        h2.update("""
                INSERT INTO published_article(article_id, title, summary, content, version, published_at)
                VALUES (57, '原发布版', '公开摘要', '公开正文', 2, '2025-02-02 10:00:00')
                """);
    }
}
