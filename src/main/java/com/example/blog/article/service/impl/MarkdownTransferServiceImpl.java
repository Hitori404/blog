package com.example.blog.article.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.blog.article.MarkdownFiles;
import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.MarkdownExportDTO;
import com.example.blog.article.entity.Article;
import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.article.mapper.ArticleMapper;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.MarkdownTransferService;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.common.exception.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.HashSet;
import java.util.List;

/** 批量导入沿用正常新建流程，导出一次读取全部选中内容，避免跨查询混入其他版本。 */
@Service
@Validated
@RequiredArgsConstructor
public class MarkdownTransferServiceImpl implements MarkdownTransferService {
    private final ArticleService articleService;
    private final ArticleMapper articleMapper;
    private final MarkdownFiles markdownFiles;

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int importDrafts(List<ArticleCreateDTO> drafts) {
        // 所有文件均已在事务外读取并解析，复用新建草稿的分类锁、版本记录和提交后的缓存失效。
        for (ArticleCreateDTO draft : drafts) {
            articleService.createArticle(draft);
        }
        return drafts.size();
    }

    /** {@inheritDoc} */
    @Override
    public byte[] exportDrafts(MarkdownExportDTO selection) {
        List<Long> ids = selection.ids();
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new BusinessException(CommonErrorCode.INVALID);
        }
        List<Article> drafts = articleMapper.selectList(Wrappers.<Article>lambdaQuery()
                .select(Article::getId, Article::getTitle, Article::getSummary, Article::getContent)
                .in(Article::getId, ids).orderByAsc(Article::getId));
        if (drafts.size() != ids.size()) {
            throw new BusinessException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
        return markdownFiles.archive(drafts);
    }
}
