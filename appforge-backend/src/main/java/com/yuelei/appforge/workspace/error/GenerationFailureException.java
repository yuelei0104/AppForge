package com.yuelei.appforge.workspace.error;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

/** 携带结构化诊断的生成异常，供 SSE 错误事件和客户端错误卡片使用。 */
public class GenerationFailureException extends BusinessException {
    private final GenerationFailure failure;

    public GenerationFailureException(Throwable original, GenerationFailure failure) {
        super(
                original instanceof BusinessException business
                        ? business.getCode()
                        : ErrorCode.OPERATION_ERROR.getCode(),
                failure.message());
        this.failure = failure;
        if (original != null) initCause(original);
    }

    public GenerationFailure failure() {
        return failure;
    }
}
