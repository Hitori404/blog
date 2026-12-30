package com.example.blog.article.service;

import com.example.blog.article.MarkdownFiles;
import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.MarkdownExportDTO;
import com.example.blog.common.exception.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 后台批量传输当前草稿，不修改已有文章及其公开快照。 */
public interface MarkdownTransferService {
    /**
     * 把已解析的文件逐一新建为草稿，返回实际创建数量。任何写入失败时整批回滚。
     *
     * @throws BusinessException 文件指定的目标分类不存在
     */
    int importDrafts(@NotEmpty @Size(max = MarkdownFiles.MAX_FILES) List<@NotNull @Valid ArticleCreateDTO> drafts);

    /**
     * 导出显式勾选的草稿为 UTF-8 Markdown 压缩包，结果包含尚未发布的修改。
     *
     * @throws BusinessException 选择中有重复标识或文章已删除
     */
    byte[] exportDrafts(@NotNull @Valid MarkdownExportDTO selection);
}
