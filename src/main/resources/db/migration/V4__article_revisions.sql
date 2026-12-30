-- 只归档将被替换的版本，避免升级时复制整个文章库。删除文章时一并清除私有历史。
CREATE TABLE article_revision (
    article_id BIGINT NOT NULL REFERENCES article(id) ON DELETE CASCADE,
    version BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    content TEXT NOT NULL,
    saved_at TIMESTAMP NOT NULL,
    PRIMARY KEY (article_id, version)
);

-- 版本条件更新已经锁住草稿行。归档与该次保存、发布或撤回同事务，失败时一起回滚。
CREATE FUNCTION archive_article_version() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO article_revision (article_id, version, title, summary, content, saved_at)
    VALUES (OLD.id, OLD.version, OLD.title, OLD.summary, OLD.content, OLD.updated_at);

    -- 升级或离线导入后，发布快照可能比现存草稿更早。首次变更时也为它留档。
    INSERT INTO article_revision (article_id, version, title, summary, content, saved_at)
    SELECT p.article_id, p.version, p.title, p.summary, p.content, p.published_at
    FROM published_article p
    WHERE p.article_id = OLD.id AND p.version < OLD.version
      AND NOT EXISTS (SELECT 1 FROM article_revision r
                      WHERE r.article_id = p.article_id AND r.version = p.version);
    RETURN NEW;
END;
$$;

CREATE TRIGGER archive_article_version BEFORE UPDATE OF version ON article
    FOR EACH ROW WHEN (OLD.version IS DISTINCT FROM NEW.version)
    EXECUTE FUNCTION archive_article_version();

-- 尚未发生过变更的旧文章也能立即比较当前草稿与已发布内容。
CREATE VIEW article_version AS
    SELECT article_id, version, title, summary, content, saved_at FROM article_revision
    UNION ALL
    SELECT id, version, title, summary, content, updated_at FROM article
    UNION ALL
    SELECT p.article_id, p.version, p.title, p.summary, p.content, p.published_at
    FROM published_article p JOIN article a ON a.id = p.article_id
    WHERE p.version < a.version AND NOT EXISTS (
        SELECT 1 FROM article_revision r WHERE r.article_id = p.article_id AND r.version = p.version
    );
