package com.yuelei.appforge.workspace.error;

import static org.junit.jupiter.api.Assertions.*;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;
import com.yuelei.appforge.workspace.vue.ProjectTask;

import org.junit.jupiter.api.Test;

import java.net.SocketTimeoutException;
import java.util.Map;

class GenerationFailureResolverTest {
    @Test
    void modelAuthenticationFailureIsModelErrorWithoutSourceFields() {
        GenerationFailure failure =
                GenerationFailureResolver.resolve(
                        new BusinessException(
                                ErrorCode.AI_CREDENTIAL_ERROR,
                                "模型 API Key 无效或已失效，请到个人设置中检查"),
                        null);
        assertNotNull(failure);
        assertEquals("MODEL", failure.category());
        assertEquals("MODEL_AUTH_FAILED", failure.code());
        assertEquals("MODEL", failure.stage());
        assertFalse(failure.retryable());
        assertNull(failure.file());
        assertTrue(failure.suggestion().contains("API Key"));
    }

    @Test
    void outputTruncationIsModelErrorAndNotRetryable() {
        GenerationFailure failure =
                GenerationFailureResolver.resolve(
                        new BusinessException(
                                ErrorCode.OPERATION_ERROR, "模型输出不完整，本次未保存"),
                        null);
        assertNotNull(failure);
        assertEquals("MODEL", failure.category());
        assertEquals("MODEL_OUTPUT_TRUNCATED", failure.code());
        assertFalse(failure.retryable());
        assertTrue(failure.suggestion().contains("简化"));
    }

    @Test
    void dockerUnavailableAndBuildTimeoutAreEnvironmentErrors() {
        GenerationFailure docker =
                GenerationFailureResolver.resolve(
                        new BusinessException(
                                ErrorCode.OPERATION_ERROR, "工程构建服务暂不可用"),
                        null);
        assertNotNull(docker);
        assertEquals("ENVIRONMENT", docker.category());
        assertEquals("ENV_DOCKER_UNAVAILABLE", docker.code());
        assertTrue(docker.retryable());

        try (var task = new ProjectTask(Map.of(), event -> {})) {
            GenerationFailure timeout =
                    GenerationFailureResolver.resolve(
                            new BusinessException(ErrorCode.OPERATION_ERROR, "工程构建超时（180 秒）"),
                            task);
            assertEquals("ENVIRONMENT", timeout.category());
            assertEquals("ENV_BUILD_TIMEOUT", timeout.code());
            assertEquals("BUILD", timeout.stage());
        }
    }

    @Test
    void rawSocketTimeoutWithoutProjectIsModelTimeout() {
        GenerationFailure failure =
                GenerationFailureResolver.resolve(new SocketTimeoutException("connect"), null);
        assertNotNull(failure);
        assertEquals("MODEL", failure.category());
        assertEquals("MODEL_TIMEOUT", failure.code());
        assertTrue(failure.retryable());
    }

    @Test
    void unrecognizedBusinessFailureIsNotForcedIntoStructuredCategory() {
        assertNull(
                GenerationFailureResolver.resolve(
                        new BusinessException(ErrorCode.OPERATION_ERROR, "构建失败"), null));
    }
}
