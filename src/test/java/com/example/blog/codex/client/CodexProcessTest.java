package com.example.blog.codex.client;

import com.example.blog.codex.enums.CodexErrorCode;
import com.example.blog.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 使用短生命周期的本地 JVM 验证管道、退出码及进程回收。 */
@Timeout(15)
class CodexProcessTest {

    private final CodexProcess runner = new CodexProcess(Duration.ofSeconds(8));

    @Test
    @DisplayName("中文内容通过标准输入原样传输，标准错误不进入返回值")
    void sendsInputViaPipe() throws Exception {
        String text = "命令符号 & | < > \" '' --option\n" + "长文本".repeat(10_000);

        assertThat(runner.start(childCommand("echo"), text)).isEqualTo(text);
    }

    @Test
    @DisplayName("子进程非零退出时屏蔽诊断和已输出的正文")
    void rejectsFailedCommand() throws Exception {
        Process process = startChild("error");

        assertThatThrownBy(() -> runner.execute(process, "敏感信息"))
                .isInstanceOf(BusinessException.class).hasMessage(CodexErrorCode.UNAVAILABLE.getMessage());
    }

    @Test
    @DisplayName("超量输出会被截断并终止进程")
    void killsExcessiveOutput() throws Exception {
        Process process = startChild("flood");

        assertThatThrownBy(() -> runner.execute(process, "正文"))
                .isInstanceOf(BusinessException.class).hasMessage(CodexErrorCode.INVALID_RESPONSE.getMessage());
        assertThat(process.waitFor(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("即使子进程拒绝读取标准输入，超时也会结束本次请求并销毁进程")
    void handlesBlockedInput() throws Exception {
        CodexProcess fastTimeout = new CodexProcess(Duration.ofMillis(300));
        Process process = startChild("block");

        assertThatThrownBy(() -> fastTimeout.execute(process, "文".repeat(32_000)))
                .isInstanceOf(BusinessException.class).hasMessage(CodexErrorCode.TIMEOUT.getMessage());
        assertThat(process.waitFor(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("调用线程被取消时保留中断状态并清理进程")
    void honorsCancellation() throws Exception {
        Process process = startChild("block");
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> runner.execute(process, "正文")).isInstanceOf(BusinessException.class);
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }
        assertThat(process.waitFor(2, TimeUnit.SECONDS)).isTrue();
    }

    private Process startChild(String mode) throws URISyntaxException, IOException {
        return childCommand(mode).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }

    private ProcessBuilder childCommand(String mode) throws URISyntaxException {
        Path classes = Path.of(FakeCli.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        return new ProcessBuilder(java.toString(), "-cp", classes.toString(), FakeCli.class.getName(), mode);
    }

    /** 在独立的 JVM 内模拟 CLI，避免模型调用和外部依赖。 */
    static class FakeCli {
        /** 按给定的测试场景消费输入、返回输出或模拟阻塞，最长等待 12 秒。 */
        public static void main(String[] args) throws Exception {
            if ("block".equals(args[0])) {
                new CountDownLatch(1).await(12, TimeUnit.SECONDS);
                return;
            }
            byte[] input = System.in.readAllBytes();
            System.err.write(input);
            if ("flood".equals(args[0])) {
                System.out.write(new byte[1_000_000]);
            } else {
                System.out.write(input);
            }
            System.out.flush();
            if ("error".equals(args[0])) {
                System.exit(1);
            }
        }
    }
}
