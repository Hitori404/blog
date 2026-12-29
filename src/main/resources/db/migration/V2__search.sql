-- 字面包含搜索保留 ILIKE 语义，公开和后台数据不可混用。
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX idx_published_title_trgm ON published_article USING gin (title gin_trgm_ops);
CREATE INDEX idx_article_title_trgm ON article USING gin (title gin_trgm_ops);
CREATE INDEX idx_article_summary_trgm ON article USING gin (summary gin_trgm_ops);
