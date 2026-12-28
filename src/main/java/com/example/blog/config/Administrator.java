package com.example.blog.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/** 唯一管理员 admin。初次设置要求持有本机初始化码，不接受账号创建或在线重置。 */
@Slf4j
@Component
public class Administrator implements UserDetailsService {
    private final Path hashFile;
    private final Path setupFile;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
    private volatile String hash;

    /** 优先加载外部哈希；首次运行在数据目录生成一次性初始化码，读写失败则不启动。 */
    public Administrator(@Value("${blog.admin-hash:}") String configured,
                         @Value("${blog.admin-file}") Path hashFile) throws IOException {
        this.hashFile = hashFile;
        this.setupFile = hashFile.resolveSibling("setup-code.txt");
        if (!configured.isBlank()) {
            hash = configured;
        } else if (Files.exists(hashFile)) {
            hash = Files.readString(hashFile).strip();
        } else {
            Files.createDirectories(hashFile.toAbsolutePath().getParent());
            if (Files.notExists(setupFile)) {
                byte[] code = new byte[16];
                new SecureRandom().nextBytes(code);
                Files.writeString(setupFile, HexFormat.of().formatHex(code), StandardOpenOption.CREATE_NEW);
            }
            log.info("请使用本机 data/setup-code.txt 内的初始化码设置管理员密码");
            return;
        }
        if (!hash.matches("[$]2[aby][$][0-9]{2}[$][./A-Za-z0-9]{53}")) {
            throw new IllegalArgumentException("管理员 BCrypt 哈希格式错误");
        }
    }

    /** 尚未设置密码时，普通登录始终失败。 */
    public boolean needsSetup() {
        return hash == null;
    }

    /** 校验一次性凭证并独占创建哈希文件。并发请求只有首个有效请求可设置密码。 */
    public synchronized boolean setup(String code, String password) throws IOException {
        if (!needsSetup() || code.length() != 32 || password.isBlank() || password.length() < 10
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            return false;
        }
        byte[] expected = Files.readAllBytes(setupFile);
        if (!MessageDigest.isEqual(expected, code.getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        String encoded = encoder.encode(password);
        Files.writeString(hashFile, encoded, StandardOpenOption.CREATE_NEW);
        hash = encoded;
        try {
            Files.deleteIfExists(setupFile);
        } catch (IOException ex) {
            log.warn("初始化码已失效，可手动清理 data/setup-code.txt");
        }
        return true;
    }

    /** 仅允许固定管理员名，未初始化或账号不匹配时抛出用户名不存在异常。 */
    @Override
    public UserDetails loadUserByUsername(String username) {
        if (needsSetup() || !"admin".equals(username)) {
            throw new UsernameNotFoundException("账号不可用");
        }
        return User.withUsername("admin").password(hash).roles("ADMIN").build();
    }
}
