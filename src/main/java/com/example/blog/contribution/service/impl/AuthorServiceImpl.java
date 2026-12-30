package com.example.blog.contribution.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.common.exception.CommonErrorCode;
import com.example.blog.contribution.dto.AuthorCreateDTO;
import com.example.blog.contribution.entity.Author;
import com.example.blog.contribution.enums.ContributionErrorCode;
import com.example.blog.contribution.mapper.AuthorMapper;
import com.example.blog.contribution.service.AuthorService;
import com.example.blog.contribution.vo.AuthorVO;
import com.example.blog.contribution.vo.TokenVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** 口令使用 BCrypt，随机令牌只持久化摘要。禁用操作同时使旧会话和令牌失效。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthorServiceImpl implements AuthorService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern BEARER = Pattern.compile("(?i:Bearer) [0-9a-f]{64}");
    private final AuthorMapper authors;
    private final BCryptPasswordEncoder encoder;

    /** {@inheritDoc} */
    @Override
    public void createAuthor(AuthorCreateDTO dto) {
        if (dto.password().getBytes(StandardCharsets.UTF_8).length > 72 || "admin".equals(dto.username())) {
            throw new BusinessException(CommonErrorCode.INVALID);
        }
        Author author = new Author();
        author.setUsername(dto.username());
        author.setDisplayName(dto.displayName());
        author.setPasswordHash(encoder.encode(dto.password()));
        try {
            authors.insert(author);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ContributionErrorCode.DUPLICATE, ex);
        }
        log.info("已创建投稿账号，username={}", dto.username());
    }

    /** {@inheritDoc} */
    @Override
    public List<AuthorVO> listAuthors() {
        return authors.listAuthors();
    }

    /** {@inheritDoc} */
    @Override
    public void setEnabled(String username, boolean enabled) {
        int affected = enabled ? authors.update(Wrappers.<Author>lambdaUpdate()
                .eq(Author::getUsername, username).set(Author::getEnabled, true)) : authors.disable(username);
        checkUpdated(affected);
        log.info("已更新作者状态，username={}，enabled={}", username, enabled);
    }

    /** {@inheritDoc} */
    @Override
    public TokenVO issueToken(String username) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        checkUpdated(authors.update(Wrappers.<Author>lambdaUpdate()
                .eq(Author::getUsername, username).eq(Author::getEnabled, true)
                .set(Author::getTokenHash, digest(token))));
        log.info("已签发投稿令牌，username={}", username);
        return new TokenVO(token);
    }

    /** {@inheritDoc} */
    @Override
    public void revokeToken(String username) {
        checkUpdated(authors.update(Wrappers.<Author>lambdaUpdate()
                .eq(Author::getUsername, username).set(Author::getTokenHash, null)));
        log.info("已撤销投稿令牌，username={}", username);
    }

    private void checkUpdated(int affected) {
        if (affected != 1) {
            throw new BusinessException(ContributionErrorCode.UNAVAILABLE);
        }
    }

    /** {@inheritDoc} */
    @Override
    public UserDetails loadAuthor(String username) {
        Author author = authors.selectById(username);
        if (author == null) {
            throw new UsernameNotFoundException("账号不可用");
        }
        return new AuthorLogin(author);
    }

    /** {@inheritDoc} */
    @Override
    public boolean isCurrent(Object principal) {
        return principal instanceof AuthorLogin login && authors.exists(Wrappers.<Author>lambdaQuery()
                .eq(Author::getUsername, login.getUsername()).eq(Author::getEnabled, true)
                .eq(Author::getSessionVersion, login.version));
    }

    /** {@inheritDoc} */
    @Override
    public String authenticateToken(String authorization) {
        if (authorization == null || !BEARER.matcher(authorization).matches()) {
            return null;
        }
        Author author = authors.selectOne(Wrappers.<Author>lambdaQuery().select(Author::getUsername)
                .eq(Author::getEnabled, true).eq(Author::getTokenHash, digest(authorization.substring(7))));
        return author == null ? null : author.getUsername();
    }

    private String digest(String token) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前运行时缺少 SHA-256", ex);
        }
    }

    /** 继承 Spring 的凭据清理行为，会话只额外保留登录时的版本。 */
    private static final class AuthorLogin extends User {
        private final long version;

        private AuthorLogin(Author author) {
            super(author.getUsername(), author.getPasswordHash(), author.getEnabled(), true, true, true,
                    AuthorityUtils.createAuthorityList("ROLE_AUTHOR"));
            version = author.getSessionVersion();
        }
    }
}
