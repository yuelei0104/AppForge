package com.yuelei.appforge.workspace.error;

import com.yuelei.appforge.ai.guardrail.GuardrailErrors;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;
import com.yuelei.appforge.workspace.AppGenerationService;
import com.yuelei.appforge.workspace.vue.ProjectTask;

import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** 将模型、环境或已知业务异常映射成稳定错误码；无法判断时返回 null 而不是硬分类。 */
public final class GenerationFailureResolver {
    private GenerationFailureResolver() {}

    public static GenerationFailure resolve(Throwable error, ProjectTask project) {
        if (error == null) return null;
        if (GuardrailErrors.message(error) != null) return null;

        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof BuildFailureException build) return build.failure();
        }

        String businessMessage = businessMessage(error);
        if (businessMessage != null) {
            GenerationFailure model = modelFailure(businessMessage);
            if (model != null) return model;
            if (businessMessage.equals("工程构建服务暂不可用")) {
                return new GenerationFailure(
                        null,
                        "ENVIRONMENT",
                        "ENV_DOCKER_UNAVAILABLE",
                        "BUILD",
                        businessMessage,
                        null,
                        null,
                        null,
                        null,
                        true,
                        "请确认 Docker Desktop 或 Docker Linux 容器引擎已启动，然后重试。");
            }
            if (businessMessage.contains("工程构建超时") || businessMessage.contains("工程生成超时")) {
                return buildTimeout(businessMessage);
            }
            if (businessMessage.contains("工程构建未通过")) {
                return new GenerationFailure(
                        null,
                        "UNKNOWN",
                        "BUILD_UNKNOWN",
                        "BUILD",
                        "暂未识别的构建错误",
                        null,
                        null,
                        null,
                        null,
                        false,
                        "请保留任务编号并稍后重试；如持续出现，请联系管理员查看构建日志。");
            }
        }

        boolean stoppedError = error instanceof AppGenerationService.GenerationStoppedException;
        boolean timeout = hasTimeout(error);
        if (project != null && (stoppedError || timeout)) return buildTimeout("工程构建超时");
        if (!stoppedError && timeout) {
            return model(
                    "MODEL_TIMEOUT",
                    "连接模型服务超时，请检查网络后重试",
                    true,
                    "请检查后端到模型服务的网络后重试。");
        }
        return null;
    }

    private static GenerationFailure modelFailure(String message) {
        if (message.contains("API Key 无效")
                || message.contains("API Key 未配置")
                || message.contains("尚未配置模型 API Key")
                || message.contains("API Key 配置无效")) {
            return model(
                    "MODEL_AUTH_FAILED",
                    message,
                    false,
                    "请检查个人设置或管理员配置的模型 API Key，修正后再重试。");
        }
        if (message.contains("模型配置不可用") || message.contains("模型配置无效")) {
            return model(
                    "MODEL_CONFIG_INVALID",
                    message,
                    false,
                    "请联系管理员检查平台模型配置。");
        }
        if (message.contains("余额不足")) {
            return model(
                    "MODEL_BALANCE_INSUFFICIENT",
                    message,
                    false,
                    "请充值或更换可用的模型 API Key 后重试。");
        }
        if (message.contains("请求过于频繁") || message.contains("额度受限")) {
            return model(
                    "MODEL_RATE_LIMITED",
                    message,
                    true,
                    "请稍后重试，或降低生成频率。");
        }
        if (message.contains("连接模型服务超时")) {
            return model(
                    "MODEL_TIMEOUT",
                    message,
                    true,
                    "请检查后端到模型服务的网络后重试。");
        }
        if (message.contains("连接模型服务失败")) {
            return model(
                    "MODEL_NETWORK_ERROR",
                    message,
                    true,
                    "请检查后端网络和模型服务地址后重试。");
        }
        if (message.contains("模型服务暂时不可用")) {
            return model(
                    "MODEL_SERVICE_UNAVAILABLE",
                    message,
                    true,
                    "模型服务暂时不可用，请稍后重试。");
        }
        if (message.contains("模型服务拒绝了本次请求")) {
            return model(
                    "MODEL_CONTENT_FILTERED",
                    message,
                    false,
                    "请调整需求或待生成内容后重试。");
        }
        if (message.contains("模型输出不完整")
                || message.contains("模型输出被截断")
                || message.contains("模型输出过长")
                || message.contains("模型输出达到长度限制")
                || message.contains("工程生成已达到输出预算")
                || message.contains("输出预算")) {
            return model(
                    "MODEL_OUTPUT_TRUNCATED",
                    message,
                    false,
                    "请简化需求或减少修改范围后重试；本次不完整的修改不会覆盖已有版本。");
        }
        if (message.contains("模型调用失败")) {
            return model(
                    "MODEL_CALL_FAILED",
                    message,
                    true,
                    "请稍后重试；如持续失败，请检查模型服务状态。");
        }
        return null;
    }

    private static GenerationFailure model(
            String code, String message, boolean retryable, String suggestion) {
        return new GenerationFailure(
                null,
                "MODEL",
                code,
                "MODEL",
                message,
                null,
                null,
                null,
                null,
                retryable,
                suggestion);
    }

    private static GenerationFailure buildTimeout(String message) {
        return new GenerationFailure(
                null,
                "ENVIRONMENT",
                "ENV_BUILD_TIMEOUT",
                "BUILD",
                message,
                null,
                null,
                null,
                null,
                true,
                "可稍后重试；如持续超时，请简化工程规模并检查构建服务资源。");
    }

    private static String businessMessage(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = error; current != null && visited.add(current); ) {
            if (current instanceof BusinessException business
                    && business.getMessage() != null
                    && !business.getMessage().isBlank()) return business.getMessage();
            current = current.getCause();
        }
        return null;
    }

    private static boolean hasTimeout(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = error; current != null && visited.add(current); ) {
            if (current instanceof SocketTimeoutException
                    || current.getClass().getSimpleName().contains("Timeout")) return true;
            current = current.getCause();
        }
        return false;
    }
}
