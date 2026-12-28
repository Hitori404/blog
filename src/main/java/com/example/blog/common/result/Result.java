package com.example.blog.common.result;

import com.example.blog.common.exception.ErrorCode;

/**
 * JSON 响应结构。
 * @param code 成功为 0，失败为模块业务码
 * @param message 提供给用户的提示
 * @param data 成功时的业务数据，失败为空
 * @param <T> 返回数据类型
 */
public record Result<T>(int code, String message, T data) {
    /** 构建成功响应，无数据的操作可传入 null。 */
    public static <T> Result<T> success(T data) {
        return new Result<>(0, "成功", data);
    }

    /** 构建不含内部细节的失败响应。 */
    public static Result<Void> failure(ErrorCode errorCode) {
        return new Result<>(errorCode.getCode(), errorCode.getMessage(), null);
    }
}
