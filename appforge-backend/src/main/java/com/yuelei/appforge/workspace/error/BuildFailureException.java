package com.yuelei.appforge.workspace.error;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

/** 构建器内部的失败载体；由生成服务补上 taskId 并在清理工作区前持久化。 */
public class BuildFailureException extends BusinessException {
    private final GenerationFailure failure;
    private final String rawLog;

    public BuildFailureException(GenerationFailure failure, String rawLog) {
        super(ErrorCode.OPERATION_ERROR, failure.message());
        this.failure = failure;
        this.rawLog = rawLog;
    }

    public static BuildFailureException environment(
            String code, String message, boolean retryable, String suggestion) {
        return new BuildFailureException(
                new GenerationFailure(
                        null,
                        "ENVIRONMENT",
                        code,
                        "BUILD",
                        message,
                        null,
                        null,
                        null,
                        null,
                        retryable,
                        suggestion),
                null);
    }

    public GenerationFailure failure() {
        return failure;
    }

    public String rawLog() {
        return rawLog;
    }
}
