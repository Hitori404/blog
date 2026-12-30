-- 历史分类用作私人整理，只有管理员明确开启后才允许访客浏览。
ALTER TABLE article_category ADD COLUMN IF NOT EXISTS visible BOOLEAN NOT NULL DEFAULT FALSE;
