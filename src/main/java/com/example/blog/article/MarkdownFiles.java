package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.entity.Article;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.common.exception.BusinessException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 编解码 UTF-8 Markdown 文件，只识别本站导出的固定文档头，不解释任意 YAML 指令。 */
@Component
@RequiredArgsConstructor
public class MarkdownFiles {
    /** 与后台默认分页大小一致，整批最坏情况仍小于 10 MiB 上传限制。 */
    public static final int MAX_FILES = 30;
    /** 最多 10 万个 UTF-16 字符的正文，另留出转义后的标题和摘要空间。 */
    public static final int MAX_FILE_BYTES = 320 * 1024;
    private static final String MARKER = "bocchi: 1";
    private final ObjectMapper json;

    /**
     * 导入普通 Markdown 时保留完整正文，以首个非空行的一级标题或文件名命名。
     * 本站导出文件优先使用文档头，绝不从文件读取发布状态和目标分类。
     *
     * @throws BusinessException 文件名、编码或导出文档头非法
     */
    public ArticleCreateDTO read(String name, byte[] bytes, Long categoryId) {
        if (name == null || !name.matches("(?i)[^/\\\\\\p{Cntrl}]+\\.(md|markdown)")) {
            throw new BusinessException(ArticleErrorCode.INVALID_MARKDOWN);
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            if (text.indexOf('\0') >= 0) {
                throw new BusinessException(ArticleErrorCode.INVALID_MARKDOWN);
            }
            String[] parts = text.split("\\r?\\n", 6);
            if (parts.length >= 2 && parts[0].equals("---") && parts[1].equals(MARKER)) {
                if (parts.length != 6 || !parts[4].equals("---")) {
                    throw new BusinessException(ArticleErrorCode.INVALID_MARKDOWN);
                }
                return new ArticleCreateDTO(metadata(parts[2], "title: "), metadata(parts[3], "summary: "),
                        parts[5], categoryId);
            }
            String first = text.lines().filter(line -> !line.isBlank()).findFirst().orElse("");
            String title = first.startsWith("# ") || first.startsWith("#\t")
                    ? first.substring(2).strip() : name.substring(0, name.lastIndexOf('.'));
            return new ArticleCreateDTO(title, "", text, categoryId);
        } catch (IOException ex) {
            throw new BusinessException(ArticleErrorCode.INVALID_MARKDOWN, ex);
        }
    }

    // 单行 JSON 字符串兼容带双引号的 YAML 标量，避免换行或分隔符改变文档头结构。
    private String metadata(String line, String key) throws IOException {
        if (!line.startsWith(key + "\"")) {
            throw new BusinessException(ArticleErrorCode.INVALID_MARKDOWN);
        }
        String value = json.readerFor(String.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(line.substring(key.length()));
        if (value.indexOf('\0') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new BusinessException(ArticleErrorCode.INVALID_MARKDOWN);
        }
        return value;
    }

    /**
     * 将校验后的草稿集合编码成扁平 ZIP。只返回完整压缩包，写入失败时抛出未检查的 IO 异常。
     * 标识前缀区分重名标题，并避开 Windows 保留设备名。
     */
    public byte[] archive(List<Article> drafts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (Article draft : drafts) {
                String title = draft.getTitle();
                int length = Math.min(50, title.codePointCount(0, title.length()));
                String safe = title.substring(0, title.offsetByCodePoints(0, length))
                        .replaceAll("[\\p{C}<>:\"/\\\\|?*.]", "_");
                zip.putNextEntry(new ZipEntry(draft.getId() + "-" + safe + ".md"));
                String header = "---\n" + MARKER + "\ntitle: " + json.writeValueAsString(title)
                        + "\nsummary: " + json.writeValueAsString(draft.getSummary()) + "\n---\n";
                zip.write(header.getBytes(StandardCharsets.UTF_8));
                zip.write(draft.getContent().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("生成 Markdown 压缩包失败", ex);
        }
        return output.toByteArray();
    }
}
