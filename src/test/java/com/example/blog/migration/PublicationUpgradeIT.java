package com.example.blog.migration;

import com.example.blog.support.PostgresTestDatabase;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 在独立空库模拟分离身份，只有测试夹具使用临时集群的超级用户。 */
class PublicationUpgradeIT {
    private DataSource owner;
    private JdbcTemplate migration;
    private JdbcTemplate app;
    private String reader;

    @BeforeEach
    void prepare() throws SQLException {
        DataSource isolated = PostgresTestDatabase.create();
        JdbcTemplate admin = new JdbcTemplate(isolated);
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String migrator = "m_" + suffix;
        reader = "r_" + suffix;
        String database;
        String url;
        try (Connection connection = isolated.getConnection()) {
            database = connection.getCatalog();
            url = connection.getMetaData().getURL().split("\\?")[0];
        }
        admin.execute("CREATE ROLE " + migrator + " LOGIN");
        admin.execute("CREATE ROLE " + reader + " LOGIN");
        admin.execute("ALTER DATABASE " + database + " OWNER TO " + migrator);
        admin.execute("REVOKE TEMP ON DATABASE " + database + " FROM PUBLIC");
        admin.execute("CREATE EXTENSION pg_trgm");
        owner = new DriverManagerDataSource(url, migrator, "");
        migration = new JdbcTemplate(owner);
        app = new JdbcTemplate(new DriverManagerDataSource(url, reader, ""));
        assertThat(app.queryForObject("SELECT current_user", String.class)).isEqualTo(reader);
        assertThat(migration.queryForObject("SELECT current_user", String.class)).isEqualTo(migrator);
    }

    private Flyway latest() {
        return Flyway.configure().dataSource(owner).group(true).load();
    }

    private void seed(String version) {
        Flyway.configure().dataSource(owner).group(true).target(version).load().migrate();
        migration.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON article, article_category, published_article TO " + reader);
        migration.execute("GRANT SELECT, INSERT ON article_revision TO " + reader);
        migration.execute("""
                INSERT INTO article_category(id, name, visible, parent_id) VALUES
                (1, '隐藏', false, NULL), (2, '下级', true, 1), (3, '公开', true, NULL);
                INSERT INTO article(id,title,summary,content,version,created_at,updated_at,category_id)
                SELECT n,'草稿'||n,'','正文',1,now(),now(),
                       CASE WHEN n <= 18 THEN 2 WHEN n < 46 THEN 3 END
                FROM generate_series(1,47) n;
                INSERT INTO published_article(article_id,title,summary,content,version,published_at)
                SELECT id,'标题'||id,'','快照',1,now() FROM article WHERE id <= 46
                """);
    }

    private List<Long> visible() {
        return migration.queryForList("SELECT article_id FROM public_article ORDER BY article_id", Long.class);
    }

    @Test
    @DisplayName("V6 原集合逐项保留，仅隐藏祖先下旧快照例外，运行角色无迁移权限仍可撤销例外")
    void upgradeSix() {
        seed("6");
        List<Long> before = migration.queryForList("SELECT article_id FROM published_article ORDER BY article_id", Long.class);
        assertThat(latest().migrate().migrationsExecuted).isEqualTo(2);
        assertThat(visible()).isEqualTo(before);
        assertThat(migration.queryForList("SELECT article_id FROM published_article WHERE legacy_public ORDER BY article_id",
                Long.class)).isEqualTo(before.subList(0, 18));
        assertThatThrownBy(() -> app.execute("SELECT * FROM flyway_schema_history")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> app.execute("CREATE TEMP TABLE denied(id int)")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> app.execute("SELECT * FROM public_article")).isInstanceOf(DataAccessException.class);
        migration.execute("GRANT SELECT ON article_scope, public_category, public_article TO " + reader);
        assertThat(app.queryForList("SELECT id FROM public_category", Long.class)).containsExactly(3L);
        assertThat(app.queryForObject("SELECT count(*) FROM public_article", Integer.class)).isEqualTo(46);
        assertThat(app.queryForList("SELECT DISTINCT category_id FROM public_article WHERE category_id IS NOT NULL",
                Long.class)).containsExactly(3L);
        app.update("UPDATE article SET private_article = true WHERE id = 1");
        app.update("UPDATE article SET private_article = false WHERE id = 1");
        app.update("UPDATE article_category SET name = '新名称' WHERE id = 1");
        assertThat(visible()).isEqualTo(before.subList(1, 46));
        app.update("UPDATE article_category SET visible = false WHERE id = 2");
        assertThat(latest().migrate().migrationsExecuted).isZero();
        assertThat(visible()).isEqualTo(before.subList(18, 46));
    }

    @Test
    @DisplayName("单独提交 V7 后按有效公开视图升级，分类受限和主动私密均不得重新公开")
    void existingSeven() {
        seed("7");
        migration.update("UPDATE article SET private_article = true WHERE id IN (1,19,46)");
        List<Long> before = visible();
        assertThat(before).hasSize(26);
        assertThat(latest().migrate().migrationsExecuted).isOne();
        assertThat(visible()).isEqualTo(before);
        assertThat(migration.queryForList("SELECT article_id FROM published_article WHERE legacy_public", Long.class)).isEmpty();
        assertThat(latest().migrate().migrationsExecuted).isZero();
        assertThat(visible()).isEqualTo(before);
    }

    @Test
    @DisplayName("V6 带数据单独升级到 V7 后事务已结束，后续 V8 不得复用原清单")
    void separateTransactions() {
        seed("6");
        Flyway.configure().dataSource(owner).group(true).target("7").load().migrate();
        List<Long> atSeven = visible();
        assertThat(atSeven).hasSize(28);
        latest().migrate();
        assertThat(visible()).isEqualTo(atSeven);
    }

    @Test
    @DisplayName("只有基线标记不能证明非空库的来源，拒绝迁移且公开集合不变")
    void unverifiedSource() {
        seed("7");
        List<Long> before = visible();
        migration.execute("CREATE SCHEMA fixture");
        migration.execute("ALTER TABLE flyway_schema_history SET SCHEMA fixture");
        Flyway baseline = Flyway.configure().dataSource(owner).group(true).baselineVersion("7").load();
        baseline.baseline();
        assertThatThrownBy(baseline::migrate).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("Cannot verify publication migration source");
        assertThat(visible()).isEqualTo(before);
    }

    @Test
    @DisplayName("已有 V7 的公开视图额外限制一篇时，集合差异阻止扩大公开并恢复原视图")
    void changedPublicView() {
        seed("7");
        migration.execute("""
                CREATE OR REPLACE VIEW public_article AS
                SELECT p.article_id, p.title, p.summary, p.content, p.published_at, a.category_id
                FROM published_article p JOIN article_scope a ON a.id = p.article_id
                WHERE NOT a.restricted AND p.article_id <> 19
                """);
        List<Long> before = visible();
        assertThatThrownBy(() -> latest().migrate()).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("Public article set changed during upgrade");
        assertThat(visible()).isEqualTo(before).doesNotContain(19L);
    }

    @Test
    @DisplayName("禁用回调导致清单缺失时中止整组迁移，恢复回调后安全重试")
    void missingCallback() {
        seed("6");
        Flyway missing = Flyway.configure().dataSource(owner).group(true).skipDefaultCallbacks(true).load();
        assertThatThrownBy(missing::migrate).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("blog_public_before_v8");
        assertThat(latest().migrate().migrationsExecuted).isEqualTo(2);
        assertThat(visible()).hasSize(46);
    }

    @Test
    @DisplayName("启动配置取消分组、拆段或禁用事务均在迁移前拒绝")
    void rejectSplitConfiguration() {
        PublicationMigrationGuard guard = new PublicationMigrationGuard();
        FluentConfiguration config = Flyway.configure().dataSource(owner);
        assertThatThrownBy(() -> guard.customize(config.group(false))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> guard.customize(config.group(true).target("7"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> guard.customize(config.target("8").executeInTransaction(false)))
                .isInstanceOf(IllegalStateException.class);
        guard.customize(config.executeInTransaction(true));
    }

    @Test
    @DisplayName("V8 回填后故障连同 V7 整组撤销，排除故障后可重新获取原清单")
    void retryAfterFailure() {
        seed("6");
        migration.execute("CREATE FUNCTION expire_branch_access() RETURNS int LANGUAGE sql AS 'SELECT 1'");
        assertThatThrownBy(() -> latest().migrate()).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("expire_branch_access");
        assertThat(migration.queryForObject("SELECT max(installed_rank) FROM flyway_schema_history", Integer.class)).isEqualTo(6);
        assertThat(migration.queryForObject("SELECT to_regclass('article_scope') IS NULL", Boolean.class)).isTrue();
        assertThat(migration.queryForObject("""
                SELECT count(*) FROM information_schema.columns WHERE table_schema = 'public'
                AND column_name IN ('private_article','legacy_public')
                """, Integer.class)).isZero();
        migration.execute("DROP FUNCTION expire_branch_access()");
        assertThat(latest().migrate().migrationsExecuted).isEqualTo(2);
        assertThat(visible()).hasSize(46);
    }

    @Test
    @DisplayName("空库一次初始化后无任何例外，重复执行不再迁移")
    void empty() {
        assertThat(latest().migrate().migrationsExecuted).isEqualTo(8);
        assertThat(visible()).isEmpty();
        assertThat(latest().migrate().migrationsExecuted).isZero();
    }
}
