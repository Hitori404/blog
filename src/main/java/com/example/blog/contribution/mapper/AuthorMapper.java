package com.example.blog.contribution.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.contribution.entity.Author;
import com.example.blog.contribution.vo.AuthorVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 登录账号的持久化入口。 */
@Mapper
public interface AuthorMapper extends BaseMapper<Author> {
    /** 批量读取账号状态，结果不携带任何凭据。 */
    List<AuthorVO> listAuthors();

    /** 对指定账号禁用并撤销所有访问凭据，返回更新行数。 */
    int disable(@Param("username") String username);
}
