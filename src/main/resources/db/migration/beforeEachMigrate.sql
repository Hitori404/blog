-- 只在跨越 V7 时使用 V6 公开规则。临时表随本次分组事务结束而消失。
DO $$
DECLARE
    previous_version text;
BEGIN
    SELECT CASE WHEN success AND type = 'SQL' THEN version ELSE 'unknown' END
    INTO previous_version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;

    IF previous_version = '6' AND to_regclass('article_scope') IS NULL THEN
        LOCK TABLE article_category, article, published_article IN ACCESS EXCLUSIVE MODE NOWAIT;
        CREATE TEMP TABLE blog_public_before_v8 ON COMMIT DROP AS
            SELECT article_id, true AS from_v6 FROM published_article;
    ELSIF to_regclass('article_scope') IS NOT NULL
          AND NOT EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass('published_article')
                          AND attname = 'legacy_public' AND NOT attisdropped)
          AND to_regclass('pg_temp.blog_public_before_v8') IS NULL THEN
        -- 已有 V7 库只承认当前公开视图，不推断历史。
        LOCK TABLE article_category, article, published_article IN ACCESS EXCLUSIVE MODE NOWAIT;
        -- 空库整组建表时可能还没有已提交的版本记录。非空库必须能证明来源。
        IF previous_version IS DISTINCT FROM '7' AND EXISTS (SELECT 1 FROM published_article) THEN
            RAISE EXCEPTION 'Cannot verify publication migration source';
        END IF;
        CREATE TEMP TABLE blog_public_before_v8 ON COMMIT DROP AS
            SELECT article_id, false AS from_v6 FROM public_article;
    END IF;
END $$;
