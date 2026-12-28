package com.example.blog.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.article.entity.Article;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 后台草稿读写，联合查询避免逐条加载快照。 */
@Mapper
public interface ArticleMapper extends BaseMapper<Article> {
    /** 返回单篇草稿及发布状态，不存在时为 null。 */
    Article getWithPublication(@Param("id") long id);

    /** 按最近修改时间倒序返回草稿及发布状态，省略正文。 */
    List<Article> listWithPublication();
}
