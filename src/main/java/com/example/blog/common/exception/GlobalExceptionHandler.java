package com.example.blog.common.exception;

import com.example.blog.common.result.Result;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** 统一转换接口异常。请求内容和底层命令不进入错误响应。 */
@Slf4j
@RestControllerAdvice
class GlobalExceptionHandler {
    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Result<Void>> business(BusinessException ex) {
        return failure(ex.getErrorCode());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Result<Void>> validation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getAllErrors().getFirst().getDefaultMessage();
        return ResponseEntity.badRequest().body(new Result<>(CommonErrorCode.INVALID.getCode(), message, null));
    }

    @ExceptionHandler({ConstraintViolationException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            MultipartException.class})
    ResponseEntity<Result<Void>> invalid() {
        return failure(CommonErrorCode.INVALID);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Result<Void>> missing() {
        return failure(CommonErrorCode.MISSING);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Result<Void>> method() {
        return failure(CommonErrorCode.METHOD);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Result<Void>> media() {
        return failure(CommonErrorCode.MEDIA);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Result<Void>> unexpected(Exception ex) {
        log.error("博客请求处理失败", ex);
        return failure(CommonErrorCode.INTERNAL);
    }

    private ResponseEntity<Result<Void>> failure(ErrorCode code) {
        return ResponseEntity.status(code.getHttpStatus()).body(Result.failure(code));
    }
}
