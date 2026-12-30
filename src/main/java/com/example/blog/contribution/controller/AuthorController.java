package com.example.blog.contribution.controller;

import com.example.blog.common.result.Result;
import com.example.blog.contribution.dto.AuthorCreateDTO;
import com.example.blog.contribution.dto.AuthorEnabledDTO;
import com.example.blog.contribution.service.AuthorService;
import com.example.blog.contribution.vo.TokenVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 仅供管理员会话创建作者和管理投稿凭据。 */
@RestController
@RequestMapping("/api/admin/authors")
@RequiredArgsConstructor
public class AuthorController {
    private final AuthorService authors;

    /** 登录名已被占用时返回 409，成功时不回传密码。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<Void> create(@Valid @RequestBody AuthorCreateDTO dto) {
        authors.createAuthor(dto);
        return Result.success(null);
    }

    /** 禁用或重新启用作者，禁用会撤销凭据。 */
    @PutMapping("/{username}/enabled")
    public Result<Void> setEnabled(@PathVariable String username, @Valid @RequestBody AuthorEnabledDTO dto) {
        authors.setEnabled(username, dto.enabled());
        return Result.success(null);
    }

    /** 生成新令牌，仅此响应包含明文。 */
    @PostMapping("/{username}/token")
    public Result<TokenVO> issue(@PathVariable String username) {
        return Result.success(authors.issueToken(username));
    }

    /** 撤销指定作者的自动投稿令牌。 */
    @DeleteMapping("/{username}/token")
    public Result<Void> revoke(@PathVariable String username) {
        authors.revokeToken(username);
        return Result.success(null);
    }
}
