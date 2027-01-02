package com.example.blog.codex.client;

import com.example.blog.codex.enums.CodexErrorCode;
import com.example.blog.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 截获进程边界检查实际生成的命令和环境，测试不会启动模型。 */
@Timeout(10)
class CodexCliClientTest {

    private final CodexProcess runner = mock(CodexProcess.class);
    private final CodexCliClient client = new CodexCliClient(runner,
            ProcessHandle.current().info().command().orElseThrow());

    @Test
    @DisplayName("正文仅走标准输入，命令和环境受限，执行失败后删除临时目录并释放并发额度")
    void isolatesCommandAndReleasesResources() throws Exception {
        String content = "正文 & --trust | --web-search live";
        AtomicReference<Path> work = new AtomicReference<>();
        when(runner.start(any(), eq(content))).thenAnswer(invocation -> {
            ProcessBuilder builder = invocation.getArgument(0);
            assertThat(builder.command()).doesNotContain(content, "--trust")
                    .containsSubsequence("exec", "--sandbox", "read-only", "--ignore-user-config")
                    .contains("--ephemeral", "--no-subagents", "approval_policy=never")
                    .containsSequence("--web-search", "live")
                    .containsSequence("--disable", "browser_use")
                    .containsSequence("--disable", "plugins")
                    .containsSequence("--disable", "shell_tool");
            assertThat(builder.environment()).doesNotContainKeys("BLOG_ADMIN_PASSWORD", "OPENAI_API_KEY");
            work.set(builder.directory().toPath());
            assertThat(work.get().resolve("schema.json")).isRegularFile();
            throw new IOException("模拟启动失败");
        }).thenReturn("下次可用");

        assertThatThrownBy(() -> client.execute("固定指令", content))
                .isInstanceOf(BusinessException.class).hasMessage(CodexErrorCode.UNAVAILABLE.getMessage());
        assertThat(work.get()).doesNotExist();
        assertThat(client.execute("固定指令", content)).isEqualTo("下次可用");
    }

    @Test
    @DisplayName("只接受外部配置的绝对路径，不从当前目录启动同名程序")
    void rejectsRelativeOverride() {
        CodexCliClient invalidClient = new CodexCliClient(runner, "relative/codex.exe");

        assertThatThrownBy(() -> invalidClient.execute("固定指令", "正文"))
                .isInstanceOf(BusinessException.class).hasMessage(CodexErrorCode.UNAVAILABLE.getMessage());
        verifyNoInteractions(runner);
    }

    @Test
    @DisplayName("已有任务时立即返回繁忙，前一请求不受影响")
    void refusesConcurrentGeneration() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(runner.start(any(), anyString())).thenAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return "生成成功";
        });

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<String> first = executor.submit(() -> client.execute("固定指令", "原文"));
            try {
                assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> client.execute("固定指令", "另一篇文章"))
                        .isInstanceOf(BusinessException.class).hasMessage(CodexErrorCode.BUSY.getMessage());
            } finally {
                release.countDown();
            }
            assertThat(first.get(3, TimeUnit.SECONDS)).isEqualTo("生成成功");
        }
    }
}
