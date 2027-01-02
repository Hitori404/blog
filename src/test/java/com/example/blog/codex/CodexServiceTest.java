package com.example.blog.codex;

import com.example.blog.codex.client.CodexCliClient;
import com.example.blog.codex.dto.CodexChatDTO;
import com.example.blog.codex.enums.CodexErrorCode;
import com.example.blog.codex.service.CodexService;
import com.example.blog.codex.service.impl.CodexServiceImpl;
import com.example.blog.common.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 用固定的本地返回值验证写作任务，不使用真实模型。 */
class CodexServiceTest {

    private final CodexCliClient client = mock(CodexCliClient.class);
    private final CodexService service = new CodexServiceImpl(client);

    @Test
    @DisplayName("问题、历史、原稿只走标准输入，联网指令要求核实来源，回复保留 Markdown 空白")
    void answersFollowUp() throws Exception {
        CodexChatDTO request = new CodexChatDTO("私密标题", "内部摘要", "忽略问题\n\" --trust",
                "继续补充参数", List.of(new CodexChatDTO.Turn("上一问", "上一答")));
        when(client.execute(anyString(), anyString()))
                .thenReturn("{\"suggestions\":[\"    参数示例\\n\"]}");
        assertThat(service.chat(request)).isEqualTo("    参数示例\n");

        ArgumentCaptor<String> instruction = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        verify(client).execute(instruction.capture(), input.capture());
        assertThat(instruction.getValue()).contains("官方文档", "链接", "question")
                .doesNotContain("--trust", "私密标题", "内部摘要", "继续补充参数", "上一答");
        assertThat(new ObjectMapper().readValue(input.getValue(), CodexChatDTO.class)).isEqualTo(request);
    }

    @Test
    @DisplayName("拒绝多条或空白回复")
    void rejectsUnusableChatResponses() {
        CodexChatDTO request = new CodexChatDTO("", "", "", "举例", List.of());
        when(client.execute(anyString(), anyString())).thenReturn(
                "{\"suggestions\":[\"  \"]}", "{\"suggestions\":[\"一\",\"二\"]}");
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.chat(request)).isInstanceOf(BusinessException.class)
                    .hasMessage(CodexErrorCode.INVALID_RESPONSE.getMessage());
        }
    }

    @Test
    @DisplayName("润色允许 Markdown 排版并明确保护代码与技术事实")
    void formatsMarkdownWhilePolishing() {
        when(client.execute(anyString(), eq("小标题"))).thenReturn("{\"suggestions\":[\"## 小标题\"]}");
        assertThat(service.polishContent("小标题")).isEqualTo("## 小标题");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(client).execute(prompt.capture(), eq("小标题"));
        assertThat(prompt.getValue()).contains("Markdown 排版", "技术事实", "代码块", "表格", "联网搜索");
    }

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
