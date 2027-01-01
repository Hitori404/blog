-- 单篇私密设置在撤回后保留。已有文章默认遵从分类的阅读范围。
ALTER TABLE article ADD COLUMN private_article BOOLEAN NOT NULL DEFAULT FALSE;

-- 从公开根节点向下遍历，任何一级未公开都会截断整个分支。
CREATE VIEW public_category AS
    WITH RECURSIVE visible_tree(id) AS (
        SELECT id FROM article_category WHERE parent_id IS NULL AND visible
        UNION ALL
        SELECT c.id FROM article_category c JOIN visible_tree parent ON c.parent_id = parent.id
        WHERE c.visible
    )
    SELECT id FROM visible_tree;

-- 分开保留主动私密与继承限制，未分类文章只看自己的开关。
CREATE VIEW article_scope AS
    SELECT a.id, a.title, a.summary, a.content, a.version, a.created_at, a.updated_at, a.category_id,
           a.starred, a.private_article, a.category_hidden, (a.private_article OR a.category_hidden) AS restricted
    FROM (
        SELECT id, title, summary, content, version, created_at, updated_at, category_id, starred, private_article,
               (category_id IS NOT NULL AND category_id NOT IN (SELECT id FROM public_category)) AS category_hidden
        FROM article
    ) a;

-- 所有公开列表、分类、双链和站点地图共用同一范围，先排除私密文章再计数和分页。
CREATE VIEW public_article AS
    SELECT p.article_id, p.title, p.summary, p.content, p.published_at, a.category_id
    FROM published_article p JOIN article_scope a ON a.id = p.article_id
    WHERE NOT a.restricted;
