-- 记录送审时的分类建议，实际归属始终由 article.category_id 决定。
-- 仅保存当时的标识，查询时核对目录。删除分类不更新历史稿件，也不与审核争抢稿件锁。
ALTER TABLE submission ADD COLUMN suggested_category_id BIGINT;
