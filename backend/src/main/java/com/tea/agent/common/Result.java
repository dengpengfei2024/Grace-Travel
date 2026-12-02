package com.tea.agent.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.slf4j.MDC;

/**
 * 统一响应体：{code, message, data, traceId}
 * 业务失败统一 HTTP 200 + code（鉴权失败 401 / 无权限 403 / 限流 429 / 系统异常 500）。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record Result<T>(int code, String message, T data, String traceId) {

    public static <T> Result<T> ok(T data) {
        return new Result<>(0, "ok", data, currentTraceId());
    }

    public static Result<Void> ok() {
        return new Result<>(0, "ok", null, currentTraceId());
    }

    public static <T> Result<T> fail(ErrorCode ec) {
        return new Result<>(ec.getCode(), ec.getMessage(), null, currentTraceId());
    }

    public static <T> Result<T> fail(ErrorCode ec, String message) {
        return new Result<>(ec.getCode(), message, null, currentTraceId());
    }

    public static <T> Result<T> fail(int code, String message) {
        return new Result<>(code, message, null, currentTraceId());
    }

    private static String currentTraceId() {
        String t = MDC.get("traceId");
        return t == null ? "n/a" : t;
    }
}