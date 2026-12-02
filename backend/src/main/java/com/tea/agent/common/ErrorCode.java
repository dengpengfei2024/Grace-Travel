package com.tea.agent.common;

import lombok.Getter;

/** 业务错误码（与接口文档附录 A 对齐） */
@Getter
public enum ErrorCode {

    OK(0, "ok", 200),

    UNAUTHORIZED(10001, "未登录", 401),
    TOKEN_EXPIRED(10002, "token 过期", 401),
    FORBIDDEN(10003, "无权限", 403),
    TENANT_MISMATCH(10004, "租户不匹配", 403),

    PARAM_INVALID(20001, "参数校验失败", 200),
    FILE_TYPE_UNSUPPORTED(20002, "文件类型不支持", 200),
    FILE_TOO_LARGE(20003, "文件过大", 200),

    BUDGET_INSUFFICIENT(30001, "预算不足", 200),
    POLICY_DENIED(30002, "制度不允许（超标/禁止）", 200),
    NEED_SPECIAL_APPROVAL(30003, "需特批", 200),
    QUOTE_EXPIRED(30004, "报价已过期", 200),
    SUPPLIER_UNAVAILABLE(30005, "供应商无可售资源", 200),
    DUPLICATE_SUBMIT(30006, "重复提交", 200),
    STATE_NOT_ALLOWED(30007, "当前状态不允许该操作", 200),
    APPROVAL_NOT_PASSED(30008, "审批未通过", 200),
    INVOICE_DUPLICATED(30009, "发票重复", 200),
    SESSION_EXPIRED(30010, "会话已过期", 200),
    RULE_NOT_PUBLISHED(30011, "规则版本未发布", 200),
    RULE_CONFLICT(30012, "规则冲突", 200),
    SINGLE_FLIGHT_BUSY(30013, "单飞执行中（返回已有 runId）", 200),
    OPINION_NOT_FOUND(30014, "意见不存在或已删除", 200),
    OPINION_FORBIDDEN(30015, "无权查看该意见", 200),
    APPROVAL_ALREADY_HANDLED(30016, "审批已被处理", 200),
    BATCH_PARTIAL_FAILED(30017, "批量审批部分失败", 200),
    TEMPLATE_VAR_MISSING(30018, "意见模板变量缺失", 200),
    SUPPLEMENT_EXPIRED(30019, "补充材料已超期", 200),
    DELEGATION_CONFLICT(30020, "代理审批冲突", 200),
    AUTO_RULE_CONFLICT(30021, "自动审批规则冲突", 200),
    TOO_FREQUENT(30022, "操作过于频繁", 200),
    DRAFT_VERSION_CONFLICT(30023, "草稿版本冲突", 200),
    DRAFT_EXPIRED(30024, "草稿已过期", 200),
    LOW_CONFIDENCE_UNCONFIRMED(30025, "低置信槽位未确认", 200),
    RATE_LIMITED(30026, "触发限流", 429),

    SUPPLIER_TIMEOUT(40001, "供应商超时", 200),
    PAY_SIGN_INVALID(40002, "支付回调验签失败", 200),
    MODEL_CALL_FAILED(40003, "模型调用失败", 200),
    MQ_PUBLISH_FAILED(40004, "消息投递失败", 200),

    SYSTEM_ERROR(50000, "系统异常", 500);

    private final int code;
    private final String message;
    private final int httpStatus;

    ErrorCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    public static ErrorCode of(int code) {
        for (ErrorCode e : values()) {
            if (e.code == code) {
                return e;
            }
        }
        return SYSTEM_ERROR;
    }
}