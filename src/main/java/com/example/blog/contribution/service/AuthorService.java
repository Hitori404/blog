package com.example.blog.contribution.service;

import com.example.blog.contribution.dto.AuthorCreateDTO;
import com.example.blog.contribution.vo.AuthorVO;
import com.example.blog.contribution.vo.TokenVO;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.List;

/** 管理作者身份，所有签发、禁用操作仅允许管理员入口调用。 */
public interface AuthorService {
    /** 创建普通作者，账号已存在或密码长度非法时拒绝。 */
    void createAuthor(AuthorCreateDTO dto);

    /** 返回管理员可见的账号和令牌状态，不返回凭据。 */
    List<AuthorVO> listAuthors();

    /** 禁用时一并废除旧登录会话和投稿令牌，账号不存在时拒绝。 */
    void setEnabled(String username, boolean enabled);

    /** 签发新令牌并撤销旧令牌，禁用账号不可签发。 */
    TokenVO issueToken(String username);

    /** 撤销指定作者令牌，账号不存在时拒绝。 */
    void revokeToken(String username);

    /** 登录时读取作者密码摘要，未知账号抛出用户名不存在异常。 */
    UserDetails loadAuthor(String username);

    /** 校验当前会话的账号是否仍启用且未被撤销。 */
    boolean isCurrent(Object principal);

    /** 仅接受合法的 Bearer 凭据，返回作者名，凭据无效时返回 null。 */
    String authenticateToken(String authorization);
}
