package com.yuelei.appforge.exception;

import lombok.Getter;

@Getter
public enum ErrorCode {

    SUCCESS(0, "ok"),
    PARAMS_ERROR(40000, "请求参数错误"),
    GUARDRAIL_REJECTED(40010, "请求未通过安全检查"),
    NOT_LOGIN_ERROR(40100, "未登录"),
    NO_AUTH_ERROR(40101, "无权限"),
    NOT_FOUND_ERROR(40400, "请求数据不存在"),
    FORBIDDEN_ERROR(40300, "禁止访问"),
    TOO_MANY_REQUEST(42900, "请求过于频繁"),
    SYSTEM_ERROR(50000, "系统内部异常"),
    GUARDRAIL_UNAVAILABLE(50310, "安全检测暂不可用"),
    OPERATION_ERROR(50001, "操作失败"),
    AI_CREDENTIAL_REQUIRED(40020, "尚未配置模型 API Key"),
    AI_CREDENTIAL_ERROR(40021, "模型 API Key 不可用"),
    AI_CREDENTIAL_CONFIG_ERROR(50020, "模型凭据配置异常");


    /**
     * 状态码
     */
    private final int code;

    /**
     * 信息
     */
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

}
