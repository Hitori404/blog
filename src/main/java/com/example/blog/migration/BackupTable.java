package com.example.blog.migration;

import lombok.extern.slf4j.Slf4j;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 只允许这三张业务表及其已知列，声明顺序就是外键依赖要求的导入顺序。 */
@Slf4j
enum BackupTable {
    /** 后台分类，必须先于文章写入。 */
    CATEGORY("article_category", "id,parent_id,name,version"),
    /** 草稿和整理信息，旧版缺少最后两列。 */
    DRAFT("article", "id,title,summary,content,version,created_at,updated_at,category_id,starred"),
    /** 独立发布快照，不可从当前草稿生成。 */
    PUBLICATION("published_article", "article_id,title,summary,content,version,published_at");

    private static final int BATCH_SIZE = 50;
    private static final String LEGACY_DRAFT_COLUMNS = "id,title,summary,content,version,created_at,updated_at";

    private final String table;
    private final String columns;
    private final String[] names;

    BackupTable(String table, String columns) {
        this.table = table;
        this.columns = columns;
        this.names = columns.split(",");
    }

    /** 只有完整的旧版双表或当前三表可以迁移，避免猜测部分升级的列含义。 */
    static boolean isLegacy(Connection source) throws SQLException {
        Map<String, Set<String>> actual = new HashMap<>();
        String sql = "SELECT table_name, column_name FROM information_schema.columns WHERE table_schema = 'PUBLIC'";
        try (Statement statement = source.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                String table = rows.getString(1).toLowerCase(Locale.ROOT);
                actual.computeIfAbsent(table, key -> new HashSet<>()).add(rows.getString(2).toLowerCase(Locale.ROOT));
            }
        }
        boolean legacy = !actual.containsKey(CATEGORY.table);
        Map<String, Set<String>> expected = new HashMap<>();
        expected.put(PUBLICATION.table, Set.of(PUBLICATION.names));
        expected.put(DRAFT.table, legacy ? Set.of(LEGACY_DRAFT_COLUMNS.split(",")) : Set.of(DRAFT.names));
        if (!legacy) {
            expected.put(CATEGORY.table, Set.of(CATEGORY.names));
        }
        if (!expected.equals(actual)) {
            throw new IllegalArgumentException("H2 备份的表或列不匹配，仅支持完整的旧版双表或当前三表");
        }
        return legacy;
    }

    /** 每批只暂存少量正文，避免把全库正文收集进 Java 集合。 */
    void copy(Connection source, Connection target, boolean legacy) throws SQLException {
        if (this == CATEGORY && legacy) {
            return;
        }
        String query = this == CATEGORY ? categoriesByDepth() : sourceQuery(legacy);
        String parameters = String.join(",", Collections.nCopies(names.length, "?"));
        String sql = "INSERT INTO " + table + " (" + columns + ") VALUES (" + parameters + ")";
        try (Statement read = source.createStatement();
             ResultSet rows = read.executeQuery(query);
             PreparedStatement write = target.prepareStatement(sql)) {
            int pending = 0;
            while (rows.next()) {
                for (int index = 0; index < names.length; index++) {
                    write.setObject(index + 1, value(rows, index));
                }
                write.addBatch();
                if (++pending == BATCH_SIZE) {
                    write.executeBatch();
                    pending = 0;
                }
            }
            if (pending > 0) {
                write.executeBatch();
            }
        }
    }

    /** 两端按主键同步前进，逐列比较完整文本、微秒时间和空值，不在日志里输出字段值。 */
    void verify(Connection source, Connection target, boolean legacy) throws SQLException {
        try (Statement read = source.createStatement();
             ResultSet originals = read.executeQuery(sourceQuery(legacy));
             Statement check = target.createStatement()) {
            check.setFetchSize(BATCH_SIZE);
            try (ResultSet migrated = check.executeQuery(orderedQuery())) {
                long count = 0;
                while (originals.next()) {
                    if (!migrated.next()) {
                        throw new IllegalStateException(table + " 目标缺少记录，源主键为 " + originals.getLong(1));
                    }
                    for (int index = 0; index < names.length; index++) {
                        if (!Objects.equals(value(originals, index), value(migrated, index))) {
                            throw new IllegalStateException(table + "." + names[index]
                                    + " 不一致，源主键为 " + originals.getLong(1));
                        }
                    }
                    count++;
                }
                if (migrated.next()) {
                    throw new IllegalStateException(table + " 目标存在多余记录，主键为 " + migrated.getLong(1));
                }
                log.info("逐字段比对通过，表名={}，行数={}", table, count);
            }
        }
    }

    /** H2 的 CLOB 和 PostgreSQL 的 TEXT 按字符串比较，时间使用本地值，避免引入时区偏移。 */
    private Object value(ResultSet rows, int index) throws SQLException {
        int position = index + 1;
        return switch (names[index]) {
            case "id", "parent_id", "category_id", "article_id", "version" -> rows.getObject(position, Long.class);
            case "starred" -> rows.getObject(position, Boolean.class);
            case "created_at", "updated_at", "published_at" -> rows.getObject(position, LocalDateTime.class);
            case "title", "summary", "content", "name" -> rows.getString(position);
            default -> throw new IllegalStateException("未声明列类型");
        };
    }

    private String orderedQuery() {
        return "SELECT " + columns + " FROM " + table + " ORDER BY " + names[0];
    }

    private String sourceQuery(boolean legacy) {
        if (!legacy) {
            return orderedQuery();
        }
        return switch (this) {
            case CATEGORY -> "SELECT NULL, NULL, NULL, NULL WHERE FALSE";
            case DRAFT -> "SELECT " + LEGACY_DRAFT_COLUMNS + ", NULL, FALSE FROM article ORDER BY id";
            case PUBLICATION -> orderedQuery();
        };
    }

    /** 父节点可能晚于子节点创建。按树深度导入，无法从根抵达的节点会被全表校验发现。 */
    private String categoriesByDepth() {
        return """
                WITH RECURSIVE ancestry(id, depth) AS (
                    SELECT id, 0 FROM article_category WHERE parent_id IS NULL
                    UNION ALL
                    SELECT c.id, a.depth + 1 FROM article_category c JOIN ancestry a ON c.parent_id = a.id
                )
                SELECT c.id, c.parent_id, c.name, c.version
                FROM article_category c JOIN ancestry a ON c.id = a.id
                ORDER BY a.depth, c.id
                """;
    }

    /** 保留已经删除文章或分类消耗过的编号，防止旧链接将来意外指向新文章。 */
    void synchronizeIdentity(Connection source, Connection target, boolean legacy, boolean importing)
            throws SQLException {
        if (this == PUBLICATION) {
            return;
        }
        long required = this == CATEGORY && legacy ? 1L : nextIdentity(source);
        try (Statement statement = target.createStatement()) {
            // 保留空目标库已消耗的编号。ALTER RESTART 随事务回滚，表名和起始值均不接受用户文本。
            if (importing && targetIdentity(statement) < required) {
                statement.execute("ALTER TABLE " + table + " ALTER COLUMN id RESTART WITH " + required);
            }
            if (targetIdentity(statement) < required) {
                throw new IllegalStateException(table + " 目标自增序列落后于原库");
            }
        }
    }

    private long targetIdentity(Statement statement) throws SQLException {
        String sql = "SELECT last_value, is_called FROM " + table + "_id_seq";
        try (ResultSet sequence = statement.executeQuery(sql)) {
            sequence.next();
            return Math.addExact(sequence.getLong(1), sequence.getBoolean(2) ? 1L : 0L);
        }
    }

    private long nextIdentity(Connection source) throws SQLException {
        String metadata = """
                SELECT identity_base FROM information_schema.columns
                WHERE table_schema = 'PUBLIC' AND table_name = ? AND column_name = 'ID' AND identity_increment = 1
                """;
        try (PreparedStatement identity = source.prepareStatement(metadata);
             Statement statement = source.createStatement();
             ResultSet highest = statement.executeQuery("SELECT COALESCE(MAX(id), 0) FROM " + table)) {
            identity.setString(1, table.toUpperCase(Locale.ROOT));
            try (ResultSet sequence = identity.executeQuery()) {
                if (!sequence.next() || sequence.getLong(1) < 1) {
                    throw new IllegalStateException(table + " 的自增序列无效或已经耗尽");
                }
                highest.next();
                return Math.max(sequence.getLong(1), Math.addExact(highest.getLong(1), 1L));
            }
        }
    }
}
