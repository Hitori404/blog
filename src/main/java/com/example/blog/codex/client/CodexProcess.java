package com.example.blog.codex.client;

import com.example.blog.codex.enums.CodexErrorCode;
import com.example.blog.common.exception.BusinessException;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 统一限制输入、输出和等待退出的总时间，接管已启动的 CLI 进程。 */
@Component
class CodexProcess {

    private static final int MAX_OUTPUT_BYTES = 256 * 1024;
    private final long timeoutNanos;

    CodexProcess(@Value("${blog.codex.timeout:90s}") Duration timeout) {
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("Codex 超时必须大于 0 且不超过 10 分钟");
        }
        this.timeoutNanos = timeout.toNanos();
    }

    String start(ProcessBuilder builder, String content) throws IOException {
        // CLI 将含原文的过程信息写入 stderr，不能与 stdout 合并或写进应用日志。
        Process process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        return execute(process, content);
    }

    String execute(Process process, String content) {
        long deadline = System.nanoTime() + timeoutNanos;
        Map<String, String> context = MDC.getCopyOfContextMap();
        FutureTask<byte[]> task = new FutureTask<>(() -> exchange(process, content, context));
        try {
            // 大段正文可能阻塞在写管道阶段，调用线程必须始终有机会处理超时或取消。
            Thread.ofVirtual().name("codex-io").start(task);
            byte[] output = task.get(timeoutNanos, TimeUnit.NANOSECONDS);
            if (output.length > MAX_OUTPUT_BYTES) {
                throw new BusinessException(CodexErrorCode.INVALID_RESPONSE);
            }
            if (!process.waitFor(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                throw new BusinessException(CodexErrorCode.TIMEOUT);
            }
            if (process.exitValue() != 0) {
                throw new BusinessException(CodexErrorCode.UNAVAILABLE);
            }
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output)).toString();
        } catch (TimeoutException error) {
            throw new BusinessException(CodexErrorCode.TIMEOUT, error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new BusinessException(CodexErrorCode.UNAVAILABLE, error);
        } catch (ExecutionException error) {
            throw new BusinessException(CodexErrorCode.UNAVAILABLE, error);
        } catch (CharacterCodingException error) {
            throw new BusinessException(CodexErrorCode.INVALID_RESPONSE, error);
        } finally {
            stop(process);
            task.cancel(true);
        }
    }

    private void stop(Process process) {
        if (!process.isAlive()) {
            return;
        }
        // 先终止持有管道的子进程，再终止 CLI，避免同步关闭阻塞中的输出流。
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.toHandle().destroyForcibly();
        try {
            // Windows 需要等工作目录句柄释放后才能删除临时目录。
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    private byte[] exchange(Process process, String content, Map<String, String> context) throws IOException {
        Map<String, String> previous = MDC.getCopyOfContextMap();
        installContext(context);
        try (InputStream response = process.getInputStream()) {
            try (OutputStream input = process.getOutputStream()) {
                input.write(content.getBytes(StandardCharsets.UTF_8));
            }
            return response.readNBytes(MAX_OUTPUT_BYTES + 1);
        } finally {
            installContext(previous);
        }
    }

    private void installContext(Map<String, String> context) {
        if (context == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
    }
}
