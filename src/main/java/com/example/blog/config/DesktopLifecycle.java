package com.example.blog.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;

/** 仅在桌面启动脚本启用。通过本机文件请求正常关闭数据库，无需对外开放停机接口。 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "blog.desktop", havingValue = "true")
class DesktopLifecycle {
    private final ConfigurableApplicationContext context;

    @EventListener(ApplicationReadyEvent.class)
    void start() throws IOException {
        Path folder = Files.createDirectories(Path.of(".local"));
        Path signal = folder.resolve("stop.request");
        Files.deleteIfExists(signal);
        WatchService watcher = folder.getFileSystem().newWatchService();
        folder.register(watcher, StandardWatchEventKinds.ENTRY_CREATE);
        Thread.ofVirtual().name("blog-stop").start(() -> waitForStop(watcher, signal));
    }

    private void waitForStop(WatchService watcher, Path signal) {
        try (watcher) {
            while (Files.notExists(signal)) {
                WatchKey key = watcher.take();
                key.pollEvents();
                if (!key.reset()) {
                    log.warn("本机停机目录已不可用");
                    return;
                }
            }
            log.info("收到本机停止请求，正在关闭博客");
            context.close();
            Files.deleteIfExists(signal);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException ex) {
            log.warn("本机停机文件处理失败", ex);
        }
    }
}
