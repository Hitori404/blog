-- 没有本事务的公开清单就让迁移失败。V7 已公开文章全部不受限，无需任何例外。
ALTER TABLE published_article ADD COLUMN legacy_public boolean NOT NULL DEFAULT false;

UPDATE published_article p SET legacy_public = true
FROM pg_temp.blog_public_before_v8 old_public JOIN article_scope a ON a.id = old_public.article_id
WHERE old_public.from_v6 AND p.article_id = a.id AND a.category_hidden AND NOT a.private_article;

-- 保留真实分类状态供管理端提示。单篇私密始终优先，分类目录仍只使用原公开树。
CREATE OR REPLACE VIEW article_scope AS
    SELECT a.id, a.title, a.summary, a.content, a.version, a.created_at, a.updated_at, a.category_id,
           a.starred, a.private_article, a.category_hidden,
           (a.private_article OR (a.category_hidden AND NOT EXISTS (
               SELECT 1 FROM published_article p WHERE p.article_id = a.id AND p.legacy_public
           ))) AS restricted
    FROM (
        SELECT id, title, summary, content, version, created_at, updated_at, category_id, starred, private_article,
               (category_id IS NOT NULL AND category_id NOT IN (SELECT id FROM public_category)) AS category_hidden
        FROM article
    ) a;

-- 公开快照不携带未公开分类的标识。
CREATE OR REPLACE VIEW public_article AS
    SELECT p.article_id, p.title, p.summary, p.content, p.published_at,
           CASE WHEN NOT a.category_hidden THEN a.category_id END AS category_id
    FROM published_article p JOIN article_scope a ON a.id = p.article_id
    WHERE NOT a.restricted;

-- 撤回会删除整行。替换快照时即使版本或正文恰好相同，也不能继承旧授权。
CREATE FUNCTION expire_public_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.legacy_public := false;
    RETURN NEW;
END $$;

-- 单独同步版本号不替换正文，重复设置非私密时保留旧快照。
CREATE TRIGGER expire_public_snapshot BEFORE INSERT OR UPDATE OF
    article_id, title, summary, content, published_at, legacy_public ON published_article
    FOR EACH ROW EXECUTE FUNCTION expire_public_snapshot();

CREATE FUNCTION expire_article_access() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE published_article SET legacy_public = false WHERE article_id = NEW.id AND legacy_public;
    RETURN NULL;
END $$;

CREATE TRIGGER expire_article_access AFTER UPDATE OF category_id, private_article ON article
    FOR EACH ROW WHEN (OLD.category_id IS DISTINCT FROM NEW.category_id OR NEW.private_article)
    EXECUTE FUNCTION expire_article_access();

-- 节点改名不影响访问。移动或修改可见性后整支恢复常规规则，即使稍后改回也不复活。
CREATE FUNCTION expire_branch_access() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    WITH RECURSIVE branch(id) AS (
        SELECT NEW.id
        UNION
        SELECT c.id FROM article_category c JOIN branch b ON c.parent_id = b.id
    )
    UPDATE published_article p SET legacy_public = false
    FROM article a JOIN branch b ON a.category_id = b.id
    WHERE p.article_id = a.id AND p.legacy_public;
    RETURN NULL;
END $$;

CREATE TRIGGER expire_branch_access AFTER UPDATE OF parent_id, visible ON article_category
    FOR EACH ROW WHEN (OLD.parent_id IS DISTINCT FROM NEW.parent_id OR OLD.visible <> NEW.visible)
    EXECUTE FUNCTION expire_branch_access();

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_temp.blog_public_before_v8 old_public FULL JOIN public_article current_public USING (article_id)
        WHERE old_public.article_id IS NULL OR current_public.article_id IS NULL
    ) THEN
        RAISE EXCEPTION 'Public article set changed during upgrade';
    END IF;
END $$;
