package com.example.blog.codex.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 当前编辑页提供的对话上下文。仅接受成对的问答，客户端不能指定系统角色或工具参数。
 *
 * @param title 全文模式下的文章标题，至多 200 字符
 * @param summary 全文模式下的摘要，至多 500 字符
 * @param content 当前正文或选段，可为空
 * @param question 本轮问题或写作要求，非空且至多 2000 字符
 * @param history 最近至多六轮完整问答，按时间升序排列
 */
public record CodexChatDTO(
        @Size(max = 200, message = "标题不能超过 200 字符") String title,
        @Size(max = 500, message = "摘要不能超过 500 字符") String summary,
        String content,
        @NotBlank(message = "请输入问题或写作要求") @Size(max = 2000, message = "问题不能超过 2000 字符")
        String question,
        @Size(max = 6, message = "最多携带最近六轮问答") List<@NotNull @Valid Turn> history) {

    /** 允许从空白草稿开始提问。缺省时不附历史。 */
    public CodexChatDTO {
        title = title == null ? "" : title;
        summary = summary == null ? "" : summary;
        content = content == null ? "" : content;
        history = history == null ? List.of() : history;
    }

    /** 总长度按浏览器的 UTF-16 单元计数，缺失字段由各自的非空约束处理。 */
    @JsonIgnore
    @AssertTrue(message = "文章、问题和历史合计不能超过 32000 字符，请缩短问题或只发送选段")
    public boolean isWithinBudget() {
        long length = (long) title.length() + summary.length() + content.length() + lengthOf(question);
        for (Turn turn : history) {
            if (turn != null) {
                length += lengthOf(turn.question()) + lengthOf(turn.answer());
            }
        }
        return length <= CodexRequestDTO.MAX_LENGTH;
    }

    private static long lengthOf(String value) {
        return value == null ? 0 : value.length();
    }

    /**
     * 已完成的一轮对话，不包含旧稿快照。
     * @param question 当时的非空问题，至多 2000 字符
     * @param answer 非空的 Markdown 回复，计入总长度
     */
    public record Turn(@NotBlank @Size(max = 2000) String question, @NotBlank String answer) {
    }
}
