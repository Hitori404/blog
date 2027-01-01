package com.example.blog.config;

import com.example.blog.article.enums.ArticleErrorCode;
import com.example.blog.codex.enums.CodexErrorCode;
import com.example.blog.common.exception.CommonErrorCode;
import com.example.blog.common.exception.ErrorCode;
import com.example.blog.contribution.enums.ContributionErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 检查各模块共享的请求边界约束。 */
class BoundaryTest {
    @Test
    @DisplayName("站点根地址保留端口，拒绝缺少域名、含账号信息、子路径、参数或片段的地址")
    void validatePublicSite() {
        PublicSite site = new PublicSite(URI.create("https://blog.example.org:8443/"));
        assertThat(site.articleUrl(70)).isEqualTo("https://blog.example.org:8443/articles/70");
        for (String root : List.of("/", "file:///site", "https://user@example.org", "https://example.org/blog",
                "https://example.org/?page=2", "https://example.org/#links")) {
            assertThatThrownBy(() -> new PublicSite(URI.create(root))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("通用、文章、投稿和 Codex 错误码全局唯一且不与成功码重复")
    void uniqueErrors() {
        Stream<ErrorCode> errors = Stream.of(CommonErrorCode.values(), ArticleErrorCode.values(),
                CodexErrorCode.values(), ContributionErrorCode.values()).flatMap(Arrays::stream);
        assertThat(errors.map(ErrorCode::getCode).toList()).doesNotHaveDuplicates().doesNotContain(0);
    }

    @Test
    @DisplayName("请求失败后仍恢复上层 traceId，工作线程复用时不遗留本次标识")
    void restoreTrace() throws Exception {
        TraceFilter trace = new TraceFilter();
        MockHttpServletResponse response = new MockHttpServletResponse();
        try (MDC.MDCCloseable ignored = MDC.putCloseable("traceId", "outer")) {
            assertThatThrownBy(() -> trace.doFilter(new MockHttpServletRequest(), response, (request, reply) -> {
                assertThat(MDC.get("traceId")).isNotBlank().isNotEqualTo("outer")
                        .isEqualTo(response.getHeader("X-Trace-Id"));
                throw new IOException("模拟连接中断");
            })).isInstanceOf(IOException.class);
            assertThat(MDC.get("traceId")).isEqualTo("outer");
        }
        trace.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (request, reply) ->
                assertThat(MDC.get("traceId")).isNotEqualTo(response.getHeader("X-Trace-Id")));
        assertThat(MDC.get("traceId")).isNull();
    }
}
