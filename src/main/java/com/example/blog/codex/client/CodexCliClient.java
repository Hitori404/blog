package com.example.blog.codex.client;

import com.example.blog.codex.enums.CodexErrorCode;
import com.example.blog.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;

/** 直接启动 Codex CLI。复用本机登录，限制环境、工具和并发，正文只写入标准输入。 */
@Slf4j
@Component
public class CodexCliClient {

    private static final String SCHEMA = "schema.json";
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    private static final Set<String> ALLOWED_ENV = Set.of(
            "PATH", "PATHEXT", "SYSTEMROOT", "SYSTEMDRIVE", "PROGRAMDATA", "APPDATA", "LOCALAPPDATA",
            "HOME", "USERPROFILE", "HOMEDRIVE", "HOMEPATH", "USER", "USERNAME", "TEMP", "TMP", "TMPDIR",
            "LANG", "LC_ALL", "CODEX_HOME", "SSL_CERT_FILE", "SSL_CERT_DIR", "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY");

    private final Semaphore slot = new Semaphore(1);
    private final CodexProcess process;
    private final String executable;

    CodexCliClient(CodexProcess process, @Value("${blog.codex.executable:}") String executable) {
        this.process = process;
        this.executable = executable;
    }

    /**
     * 提交系统内置指令和通过校验的正文，返回原始 JSON，禁止将用户文本拼入指令参数。
     * @throws BusinessException 当前已有请求、CLI 不可用、超时或输出超限
     */
    public String execute(String instruction, String content) {
        if (!slot.tryAcquire()) {
            throw new BusinessException(CodexErrorCode.BUSY);
        }
        try {
            Path directory = Files.createTempDirectory("blog-codex-");
            try {
                return runInDirectory(directory, instruction, content);
            } finally {
                cleanup(directory);
            }
        } catch (IOException | InvalidPathException error) {
            throw new BusinessException(CodexErrorCode.UNAVAILABLE, error);
        } finally {
            slot.release();
        }
    }

    private String runInDirectory(Path directory, String instruction, String content) throws IOException {
        try (InputStream schema = new ClassPathResource("prompts/" + SCHEMA).getInputStream()) {
            Files.copy(schema, directory.resolve(SCHEMA));
        }
        // 只读模式仍可能读取本地文件。额外禁用命令、插件、浏览器和记忆，避免继承博客配置及凭据。
        ProcessBuilder builder = new ProcessBuilder(resolveExecutable(), "--no-daemon", "exec",
                "--sandbox", "read-only", "--ignore-user-config", "--skip-git-repo-check", "--ephemeral",
                "--no-subagents", "--no-read-memories", "--web-search", "disabled", "--disable", "shell_tool",
                "--disable", "shell_snapshot", "--disable", "apps", "--disable", "plugins", "--disable", "hooks",
                "--disable", "computer_use", "--disable", "browser_use", "--disable", "view_image",
                "--disable", "image_generation", "--disable", "code_mode_host", "--disable", "multi_agent_v2",
                "--disable", "goals", "-c", "project_doc_max_bytes=0", "-c", "approval_policy=never",
                "--output-schema", SCHEMA, instruction);
        builder.directory(directory.toFile());
        builder.environment().keySet().removeIf(key -> !ALLOWED_ENV.contains(key.toUpperCase(Locale.ROOT)));
        return process.start(builder, content);
    }

    private String resolveExecutable() {
        if (!executable.isBlank()) {
            Path path = Path.of(executable);
            if (!path.isAbsolute() || !Files.isExecutable(path) || !Files.isRegularFile(path)
                    || (WINDOWS && !executable.toLowerCase(Locale.ROOT).endsWith(".exe"))) {
                throw new BusinessException(CodexErrorCode.UNAVAILABLE);
            }
            return path.toString();
        }
        if (WINDOWS && System.getenv("APPDATA") != null) {
            Path binary = npmBinary();
            if (binary.isAbsolute() && Files.isRegularFile(binary) && Files.isExecutable(binary)) {
                return binary.toString();
            }
        }
        // 跳过空路径和相对路径，避免 Windows 优先加载博客当前目录中的同名程序。
        String pathVariable = Objects.requireNonNullElse(System.getenv("PATH"), "");
        for (String entry : pathVariable.split(File.pathSeparator)) {
            Path binary = Path.of(entry.replace("\"", ""), WINDOWS ? "codex.exe" : "codex");
            if (binary.isAbsolute() && Files.isRegularFile(binary) && Files.isExecutable(binary)) {
                return binary.toString();
            }
        }
        throw new BusinessException(CodexErrorCode.UNAVAILABLE);
    }

    // npm 默认暴露的是 cmd 和 ps1 脚本。优先定位随包安装的原生程序，无须借助命令解释器。
    private Path npmBinary() {
        boolean arm = "aarch64".equals(System.getProperty("os.arch"));
        return Path.of(System.getenv("APPDATA"), "npm/node_modules/@openai/codex/node_modules/@openai",
                arm ? "codex-win32-arm64" : "codex-win32-x64", "vendor",
                arm ? "aarch64-pc-windows-msvc" : "x86_64-pc-windows-msvc", "bin", "codex.exe");
    }

    private void cleanup(Path directory) {
        try {
            Files.deleteIfExists(directory.resolve(SCHEMA));
            Files.deleteIfExists(directory);
        } catch (IOException error) {
            log.warn("Codex 临时工作目录未能清理，错误类型为 {}", error.getClass().getSimpleName());
        }
    }
}
