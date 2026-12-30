package com.example.blog.article.controller;

import com.example.blog.article.MarkdownFiles;
import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.MarkdownExportDTO;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.service.MarkdownTransferService;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.common.result.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 管理员批量上传和下载 Markdown 草稿，沿用后台身份验证和 CSRF 防护。 */
@RestController
@RequestMapping("/api/admin/markdown")
@RequiredArgsConstructor
public class AdminMarkdownController {
    private final MarkdownTransferService transfer;
    private final MarkdownFiles markdownFiles;

    /**
     * 读取一批文件并导入同一可选分类，成功返回新草稿数。文件超限或格式错误时整批拒绝。
     *
     * @throws IOException 读取上传内容失败
     */
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Result<Integer> importFiles(@RequestParam(required = false) List<MultipartFile> files,
                                       @RequestParam(required = false) Long categoryId) throws IOException {
        if (files == null || files.isEmpty() || files.size() > MarkdownFiles.MAX_FILES) {
            throw new BusinessException(ArticleErrorCode.TRANSFER_LIMIT);
        }
        List<ArticleCreateDTO> drafts = new ArrayList<>(files.size());
        for (MultipartFile file : files) {
            if (file.getSize() > MarkdownFiles.MAX_FILE_BYTES) {
                throw new BusinessException(ArticleErrorCode.TRANSFER_LIMIT);
            }
            drafts.add(markdownFiles.read(file.getOriginalFilename(), file.getBytes(), categoryId));
        }
        return Result.success(transfer.importDrafts(drafts));
    }

    /** 下载选中草稿的 ZIP，任一文章不存在时返回 404。 */
    @PostMapping("/export")
    public ResponseEntity<byte[]> exportFiles(@Valid @RequestBody MarkdownExportDTO selection) {
        String disposition = ContentDisposition.attachment().filename("articles.zip").build().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(transfer.exportDrafts(selection));
    }
}
