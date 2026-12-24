package com.yuelei.appforge.ai;

import com.yuelei.appforge.ai.credential.AiCredentialSource;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

import dev.langchain4j.exception.*;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** 将供应商异常转成不含响应正文、URL 或密钥的用户提示。 */
public final class ModelErrorTranslator {
    private ModelErrorTranslator() {}

    public static BusinessException translate(Throwable error, AiCredentialSource source) {
        if (error instanceof BusinessException business) return business;
        Integer status = status(error);
        if (status != null) return httpStatus(status, source);
        if (has(error, AuthenticationException.class)) {
            return source == AiCredentialSource.USER
                    ? new BusinessException(
                            ErrorCode.AI_CREDENTIAL_ERROR,
                            "模型 API Key 无效或已失效，请到个人设置中检查")
                    : new BusinessException(
                            ErrorCode.AI_CREDENTIAL_CONFIG_ERROR,
                            "平台模型 API Key 配置无效，请联系管理员");
        }
        if (has(error, RateLimitException.class)) {
            return source == AiCredentialSource.USER
                    ? new BusinessException(
                            ErrorCode.AI_CREDENTIAL_ERROR,
                            "模型 API Key 请求过于频繁或额度受限，请稍后重试")
                    : new BusinessException(
                            ErrorCode.AI_CREDENTIAL_ERROR, "平台模型请求过于频繁，请稍后重试");
        }
        if (has(error, TimeoutException.class)
                || has(error, HttpConnectTimeoutException.class)
                || has(error, java.net.SocketTimeoutException.class)) {
            return new BusinessException(
                    ErrorCode.AI_CREDENTIAL_ERROR, "连接模型服务超时，请检查网络后重试");
        }
        if (has(error, ConnectException.class)
                || has(error, UnresolvedModelServerException.class)) {
            return new BusinessException(
                    ErrorCode.AI_CREDENTIAL_ERROR, "连接模型服务失败，请检查网络后重试");
        }
        if (has(error, InternalServerException.class)) {
            return new BusinessException(
                    ErrorCode.AI_CREDENTIAL_ERROR, "模型服务暂时不可用，请稍后重试");
        }
        if (has(error, ContentFilteredException.class)) {
            return new BusinessException(
                    ErrorCode.OPERATION_ERROR, "模型服务拒绝了本次请求，请调整需求后重试");
        }
        if (has(error, InvalidRequestException.class)
                || has(error, ModelNotFoundException.class)
                || has(error, UnsupportedFeatureException.class)) {
            return new BusinessException(
                    ErrorCode.AI_CREDENTIAL_CONFIG_ERROR, "平台模型配置不可用，请联系管理员");
        }
        return new BusinessException(
                ErrorCode.AI_CREDENTIAL_ERROR, "模型调用失败，请稍后重试");
    }

    public static BusinessException forHttpStatus(int status, AiCredentialSource source) {
        return httpStatus(status, source);
    }

    private static BusinessException httpStatus(int status, AiCredentialSource source) {
        if (status == 401 || status == 403) {
            return source == AiCredentialSource.USER
                    ? new BusinessException(
                            ErrorCode.AI_CREDENTIAL_ERROR,
                            "模型 API Key 无效或已失效，请到个人设置中检查")
                    : new BusinessException(
                            ErrorCode.AI_CREDENTIAL_CONFIG_ERROR,
                            "平台模型 API Key 配置无效，请联系管理员");
        }
        if (status == 402) {
            return source == AiCredentialSource.USER
                    ? new BusinessException(
                            ErrorCode.AI_CREDENTIAL_ERROR,
                            "模型 API Key 余额不足，请充值或更换 Key")
                    : new BusinessException(
                            ErrorCode.AI_CREDENTIAL_CONFIG_ERROR,
                            "平台模型账户余额不足，请联系管理员");
        }
        if (status == 429) {
            return source == AiCredentialSource.USER
                    ? new BusinessException(
                            ErrorCode.AI_CREDENTIAL_ERROR,
                            "模型 API Key 请求过于频繁或额度受限，请稍后重试")
                    : new BusinessException(
                            ErrorCode.AI_CREDENTIAL_ERROR, "平台模型请求过于频繁，请稍后重试");
        }
        if (status == 400 || status == 404) {
            return new BusinessException(
                    ErrorCode.AI_CREDENTIAL_CONFIG_ERROR, "平台模型配置不可用，请联系管理员");
        }
        return new BusinessException(
                ErrorCode.AI_CREDENTIAL_ERROR, "模型服务暂时不可用，请稍后重试");
    }

    private static Integer status(Throwable error) {
        for (Throwable current = error; current != null; ) {
            if (current instanceof HttpException http) return http.statusCode();
            current = current.getCause();
        }
        return null;
    }

    private static boolean has(Throwable error, Class<? extends Throwable> type) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = error; current != null && visited.add(current); ) {
            if (type.isInstance(current)) return true;
            current = current.getCause();
        }
        return false;
    }
}
