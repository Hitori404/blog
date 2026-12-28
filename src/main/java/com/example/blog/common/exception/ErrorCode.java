package com.example.blog.common.exception;

import org.springframework.http.HttpStatus;

/** 各模块向客户端公开的错误契约，不携带内部异常细节。 */
public interface ErrorCode {
    /** 返回全局唯一的业务码。 */
    int getCode();

    /** 返回可直接展示的中文提示。 */
    String getMessage();

    /** 返回匹配错误语义的 HTTP 状态。 */
    HttpStatus getHttpStatus();
}
