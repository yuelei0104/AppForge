package com.yuelei.appforge.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.yuelei.appforge.ai.credential.AiCredentialSource;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.RateLimitException;

import org.junit.jupiter.api.Test;

class ModelErrorTranslatorTest {
    @Test
    void userKeyFailuresHaveSpecificMessagesAndDoNotExposeProviderData() {
        BusinessException auth =
                ModelErrorTranslator.translate(
                        new AuthenticationException("provider secret body"),
                        AiCredentialSource.USER);
        assertEquals(ErrorCode.AI_CREDENTIAL_ERROR.getCode(), auth.getCode());
        assertTrue(auth.getMessage().contains("个人设置"));
        assertFalse(auth.getMessage().contains("provider secret body"));

        BusinessException rate =
                ModelErrorTranslator.translate(
                        new RateLimitException("provider secret body"), AiCredentialSource.USER);
        assertTrue(rate.getMessage().contains("频繁"));

        BusinessException balance =
                ModelErrorTranslator.forHttpStatus(402, AiCredentialSource.USER);
        assertTrue(balance.getMessage().contains("余额"));
    }

    @Test
    void platformConfigurationErrorsAreSeparatedFromUserKeyErrors() {
        BusinessException auth =
                ModelErrorTranslator.translate(
                        new AuthenticationException("provider secret body"),
                        AiCredentialSource.PLATFORM);
        assertEquals(ErrorCode.AI_CREDENTIAL_CONFIG_ERROR.getCode(), auth.getCode());
        assertTrue(auth.getMessage().contains("管理员"));

        BusinessException badRequest =
                ModelErrorTranslator.translate(
                        new HttpException(400, "provider body"), AiCredentialSource.USER);
        assertEquals(ErrorCode.AI_CREDENTIAL_CONFIG_ERROR.getCode(), badRequest.getCode());
        assertFalse(badRequest.getMessage().contains("provider body"));
    }
}
