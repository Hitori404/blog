package com.example.blog.article.service;

import com.example.blog.article.vo.ReaderPageVO;
import com.example.blog.common.exception.BusinessException;

/** 只读访问已授权的文章及公开的分类路径和双向引用。 */
public interface ReaderService {
    /**
     * 加载当前身份可读的文章，导航与引用始终只列出公开文章。
     *
     * @param id 文章标识
     * @return 阅读页及关联的公开文章入口
     * @throws BusinessException 文章不存在、未发布或无权阅读时抛出
     */
    ReaderPageVO getPage(long id);
}
