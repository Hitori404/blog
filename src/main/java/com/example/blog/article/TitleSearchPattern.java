package com.example.blog.article;

/** 公开标题与后台标题、摘要检索共用的字面子串匹配规则。 */
public final class TitleSearchPattern {
    private TitleSearchPattern() {
    }

    /**
     * 将已去除首尾空白的关键词转换为 ILIKE 绑定参数，配合 ESCAPE '!' 使用。
     * 先转义转义符本身，避免用户输入的百分号和下划线被当作通配符。
     *
     * @param keyword 原始关键词，可为空
     * @return 两端含通配符的模式，null 或空串表示不筛选并返回 null
     */
    public static String containsLiteral(String keyword) {
        if (keyword == null || keyword.isEmpty()) {
            return null;
        }
        return "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
