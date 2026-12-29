package com.example.blog.article.mapper;

import com.example.blog.article.vo.PublishedArticleSummaryVO;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;

/**
 * 公开快照排序边界。游标仅用于定位，公开查询始终独立校验关键词并且只读发布表。
 *
 * @param publishedAt 数据库返回的发布时间，保留小数秒
 * @param articleId 同一发布时间内的文章标识
 * @param previous 为 true 时向较新的文章翻页
 */
public record PublicationCursor(LocalDateTime publishedAt, long articleId, boolean previous) {
    private static final int MAX_TOKEN_LENGTH = 2048;

    /**
     * 将边界绑定到目标页、每页数量和搜索条件，使用 URL 安全字符以兼容旧链接。
     *
     * @param edge 下一页取当前末项，上一页取当前首项
     * @param previous 是否向前翻页
     * @param keyword 去除首尾空白后的关键词
     * @param page 目标页码
     * @param pageSize 每页数量
     * @return 可直接传给模板的游标
     */
    public static String encode(PublishedArticleSummaryVO edge, boolean previous, String keyword,
                                int page, int pageSize) {
        String token = (previous ? "p" : "n") + "|" + page + "|" + pageSize + "|" + edge.id()
                + "|" + edge.publishedAt() + "|" + keyword;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 解析可选游标。用户手动修改关键词或页码时，忽略原有边界，按页码重新定位。
     *
     * @param token 地址栏中的游标，可为空
     * @param keyword 本次检索的关键词
     * @param page 本次请求的页码
     * @param pageSize 本次请求的每页数量
     * @return 有效排序边界，缺失、损坏或不匹配时返回 null
     */
    public static PublicationCursor decode(String token, String keyword, int page, int pageSize) {
        if (token == null || token.isEmpty() || token.length() > MAX_TOKEN_LENGTH) {
            return null;
        }
        try {
            String text = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            // 关键词放在最后并限制拆分次数，以允许关键词本身包含分隔符。
            String[] fields = text.split("\\|", 6);
            if (fields.length != 6 || !("p".equals(fields[0]) || "n".equals(fields[0]))
                    || Integer.parseInt(fields[1]) != page || Integer.parseInt(fields[2]) != pageSize
                    || !fields[5].equals(keyword)) {
                return null;
            }
            long id = Long.parseLong(fields[3]);
            LocalDateTime time = LocalDateTime.parse(fields[4]);
            if (id <= 0 || time.getYear() < 1 || time.getYear() > 9999) {
                return null;
            }
            return new PublicationCursor(time, id, "p".equals(fields[0]));
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            return null;
        }
    }
}
