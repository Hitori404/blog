package com.example.blog.common.exception;

import lombok.Getter;

/** 业务失败；对外仅展示错误码及预定义消息。 */
@Getter
public class BusinessException extends RuntimeException {
    private final ErrorCode errorCode;

    /** 用已注册的错误码报告业务失败。 */
    public BusinessException(ErrorCode errorCode) {
        this(errorCode, null);
    }

    /** 保留底层原因用于诊断，不将原因传给客户端。 */
    public BusinessException(ErrorCode errorCode, Throwable cause) {
        super(errorCode.getMessage(), cause);
        this.errorCode = errorCode;
    }
}
