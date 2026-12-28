package com.example.blog.codex;

import com.example.blog.codex.client.CodexCliClient;
import com.example.blog.codex.enums.CodexErrorCode;
import com.example.blog.codex.service.CodexService;
import com.example.blog.codex.service.impl.CodexServiceImpl;
import com.example.blog.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 用固定的本地返回值验证写作任务，不使用真实模型。 */
class CodexServiceTest {

    private final CodexCliClient client = mock(CodexCliClient.class);
    private final CodexService service = new CodexServiceImpl(client);

    @Test
    @DisplayName("标题顺序稳定，摘要去除首尾空白，选区润色保留 Markdown 缩进和换行")
    void returnsOnlyValidatedSuggestions() {
        when(client.execute(anyString(), eq("这是标题素材")))
                .thenReturn("{\"suggestions\":[\" 茶 \",\"花\",\"山\"]}");
        when(client.execute(anyString(), eq("这是摘要素材")))
                .thenReturn("{\"suggestions\":[\" 黄昏 \"]}");
        when(client.execute(anyString(), eq("    缩进正文\n")))
                .thenReturn("{\"suggestions\":[\"    新正文\\n\"]}");

        assertThat(service.generateTitles("这是标题素材")).containsExactly("茶", "花", "山");
        assertThat(service.generateSummary("这是摘要素材")).isEqualTo("黄昏");
        assertThat(service.polishContent("    缩进正文\n")).isEqualTo("    新正文\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "噪声或错误消息", "null", "{}", "{\"suggestions\":[\"甲\",\"乙\"]}",
            "{\"suggestions\":[\"甲\",\"乙\",\" 甲 \"]}", "{\"suggestions\":[\"甲\",\"乙\",null]}",
            "{\"suggestions\":[\"甲\",\"乙\",\" \"]}", "{\"suggestions\":[\"甲\",\"乙\",42]}",
            "{\"suggestions\":[\"甲\",\"乙\",\"丙\"],\"leak\":true}",
            "{\"suggestions\":[\"甲\",\"乙\",\"丙\"]}{}"
    })
    @DisplayName("拒绝畸形输出、附加字段和无效候选标题")
    void rejectsMalformedTitles(String response) {
        when(client.execute(anyString(), anyString())).thenReturn(response);

        assertThatThrownBy(() -> service.generateTitles("正文"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(CodexErrorCode.INVALID_RESPONSE.getMessage());
    }

    @Test
    @DisplayName("摘要过长时拒绝返回，避免采纳后无法保存")
    void rejectsOversizedSummary() {
        when(client.execute(anyString(), anyString()))
                .thenReturn("{\"suggestions\":[\"" + "文".repeat(501) + "\"]}");

        assertThatThrownBy(() -> service.generateSummary("正文")).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("空白正文和超长正文在启动 CLI 前即被拒绝")
    void rejectsUnsuitableInput() {
        assertThatThrownBy(() -> service.generateSummary("   ")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.polishContent("文".repeat(32_001))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(client);
    }
}
