package com.example.blog.codex.enums;

import com.example.blog.common.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 写作助手错误码，不包含底层命令、文章、模型输出或本机信息。 */
@Getter
@RequiredArgsConstructor
public enum CodexErrorCode implements ErrorCode {
    /** 空白或超长的原文。 */
    INVALID_INPUT(3001, "请提交 1 至 32000 个字符的正文或选区", HttpStatus.BAD_REQUEST),
    /** 同一时刻仅允许一个生成任务。 */
    BUSY(3002, "Codex 正在处理上一条请求，请稍后再试", HttpStatus.TOO_MANY_REQUESTS),
    /** 本地命令缺失、执行失败或被取消。 */
    UNAVAILABLE(3003, "Codex 暂不可用，请检查 CLI 安装、登录状态和网络", HttpStatus.SERVICE_UNAVAILABLE),
    /** 生成时间超过上限。 */
    TIMEOUT(3004, "Codex 响应超时，请缩短内容后重试", HttpStatus.GATEWAY_TIMEOUT),
    /** 输出结构或内容不符合当前任务。 */
    INVALID_RESPONSE(3005, "Codex 返回的建议不符合要求，请重试", HttpStatus.BAD_GATEWAY);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;
}
