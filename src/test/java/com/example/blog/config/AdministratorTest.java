package com.example.blog.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 只在测试目录创建一次性凭证，验证唯一管理员在首次启动和重启时的行为。 */
class AdministratorTest {
    @Test
    @DisplayName("只有有效初始化码可以设置一次密码，重启不丢失、不重开初始化入口")
    void initializeOnce(@TempDir Path directory) throws IOException {
        Path hashFile = directory.resolve("admin.bcrypt");
        Path codeFile = directory.resolve("setup-code.txt");
        Administrator owner = new Administrator("", hashFile);
        String code = Files.readString(codeFile);
        String password = UUID.randomUUID().toString();

        assertThatThrownBy(() -> owner.loadUserByUsername("admin")).isInstanceOf(UsernameNotFoundException.class);
        assertThat(owner.setup("x".repeat(32), password)).isFalse();
        assertThat(owner.setup(code, "short")).isFalse();
        assertThat(owner.setup(code, "夏".repeat(25))).isFalse();
        assertThat(owner.setup(code, password)).isTrue();
        assertThat(codeFile).doesNotExist();
        assertThat(Files.readString(hashFile)).doesNotContain(password);
        assertThat(owner.setup(code, UUID.randomUUID().toString())).isFalse();

        Administrator restarted = new Administrator("", hashFile);
        assertThat(restarted.needsSetup()).isFalse();
        assertThatThrownBy(() -> restarted.loadUserByUsername("reader"))
                .isInstanceOf(UsernameNotFoundException.class);
        String stored = restarted.loadUserByUsername("admin").getPassword();
        assertThat(new BCryptPasswordEncoder().matches(password, stored)).isTrue();
        assertThat(restarted.setup(code, password)).isFalse();
        assertThat(codeFile).doesNotExist();
    }

    @Test
    @DisplayName("外部哈希配置直接生效，明文配置拒绝启动")
    void configuredOwner(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("admin.bcrypt");
        String hash = new BCryptPasswordEncoder().encode(UUID.randomUUID().toString());
        Administrator owner = new Administrator(hash, file);
        assertThat(owner.loadUserByUsername("admin").getPassword()).isEqualTo(hash);
        assertThat(directory.resolve("setup-code.txt")).doesNotExist();
        assertThatThrownBy(() -> new Administrator("invalid", file)).isInstanceOf(IllegalArgumentException.class);
    }
}
