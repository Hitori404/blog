package com.example.blog.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 系统通用错误，1000 段。 */
@Getter
@RequiredArgsConstructor
public enum CommonErrorCode implements ErrorCode {
    /** 请求格式或字段范围有误。 */
    INVALID(1001, "请检查填写的内容和格式", HttpStatus.BAD_REQUEST),
    /** 管理员会话缺失或过期。 */
    UNAUTHORIZED(1002, "请先登录后台", HttpStatus.UNAUTHORIZED),
    /** 无权写入或防伪令牌已失效。 */
    FORBIDDEN(1003, "无权操作或页面已过期，请重新登录", HttpStatus.FORBIDDEN),
    /** 路径没有对应资源。 */
    MISSING(1004, "找不到这个页面", HttpStatus.NOT_FOUND),
    /** 请求方法错误。 */
    METHOD(1005, "请求方式不支持", HttpStatus.METHOD_NOT_ALLOWED),
    /** 请求体格式错误。 */
    MEDIA(1006, "请使用 JSON 格式", HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    /** 服务内部错误。 */
    INTERNAL(1099, "操作未完成，请稍后重试", HttpStatus.INTERNAL_SERVER_ERROR);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;
}
