package com.example.blog.article.service;

import com.example.blog.article.vo.ReaderPageVO;
import com.example.blog.common.exception.BusinessException;

/** 只读访问公开文章、分类路径及双向引用。 */
public interface ReaderService {
    /**
     * 加载当前文章的阅读页，管理员访问时也只返回公开数据。
     *
     * @param id 文章标识
     * @return 阅读页及关联的公开文章入口
     * @throws BusinessException 文章不存在或尚未公开时抛出
     */
    ReaderPageVO getPage(long id);
}
