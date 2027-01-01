package com.example.blog.contribution.convert;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.contribution.dto.SubmissionCreateDTO;
import com.example.blog.contribution.entity.Submission;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

/** 作者只可写入内容字段，审核人可指定归档分类与可见性。 */
@Mapper(componentModel = "spring")
public interface SubmissionConverter {
    /** 从新稿提取内容，不允许指定作者或状态。 */
    @BeanMapping(ignoreByDefault = true)
    @Mapping(target = "title", source = "title")
    @Mapping(target = "summary", source = "summary")
    @Mapping(target = "content", source = "content")
    Submission toEntity(SubmissionCreateDTO dto);

    /** 保存完整稿件，缺省正文和摘要按空字符串处理。 */
    @BeanMapping(ignoreByDefault = true)
    @Mapping(target = "title", source = "title")
    @Mapping(target = "summary", defaultValue = "")
    @Mapping(target = "content", defaultValue = "")
    void update(ArticleUpdateDTO dto, @MappingTarget Submission submission);

    /** 只把被审核的内容和管理员选定的分类、可见性写入正式文章。 */
    @Mapping(target = "categoryId", source = "categoryId")
    @Mapping(target = "privateArticle", source = "privateArticle")
    ArticleCreateDTO toArticle(Submission submission, Long categoryId, Boolean privateArticle);
}
