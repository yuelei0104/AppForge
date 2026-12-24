package com.yuelei.appforge.ai.credential;

import com.yuelei.appforge.ai.AiModelFactory;
import com.yuelei.appforge.config.ByokProperties;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

import jakarta.annotation.Resource;

import org.springframework.stereotype.Service;

/** 每个任务启动时解析一次凭据快照；后续模型调用只使用这个快照。 */
@Service
public class AiCredentialResolver {
    @Resource private AiCredentialRepository repository;
    @Resource private CredentialCipher cipher;
    @Resource private ByokProperties properties;
    @Resource private SystemSettingService settings;
    @Resource private AiModelFactory models;
    @Resource private AiProviderPreferenceService preference;

    public AiCredential resolve(long userId) {
        return resolve(userId, preference == null ? AiProvider.DEEPSEEK : preference.selected(userId));
    }

    public AiCredential resolve(long userId, String provider) {
        if (!AiProvider.supported(provider)) {
            throw new BusinessException(
                    ErrorCode.PARAMS_ERROR, "不支持的模型 Provider：" + provider);
        }
        AiCredentialRepository.Row row =
                properties.isEnabled()
                        ? repository.find(userId, provider)
                        : null;
        if (row != null && row.enabled()) {
            String key =
                    cipher.decrypt(row.ciphertext(), row.nonce(), row.cipherVersion());
            if (key == null || key.isBlank()) throw configError();
            return AiCredential.user(
                    userId,
                    provider,
                    row.version(),
                    key,
                    row.keyHint());
        }
        if (settings.platformFallbackEnabled()) {
            if (!models.platformKeysConfigured(provider)) {
                throw platformConfigError(provider);
            }
            if (AiProvider.DEEPSEEK.equals(provider)) {
                return AiCredential.platform(userId, provider);
            }
            return AiCredential.platform(
                    userId, provider, models.platformApiKey(provider));
        }
        if (!properties.isEnabled()) {
            throw new BusinessException(
                    ErrorCode.AI_CREDENTIAL_REQUIRED,
                    "管理员已关闭 BYOK 且平台兜底未开启，请启用 Key 或联系管理员");
        }
        if (row != null) {
            throw new BusinessException(
                    ErrorCode.AI_CREDENTIAL_REQUIRED,
                    "我的 " + AiProvider.label(provider)
                            + " API Key 已停用且平台默认 Key 未开启，请启用 Key 或联系管理员");
        }
        throw new BusinessException(
                ErrorCode.AI_CREDENTIAL_REQUIRED, "尚未配置模型 API Key，请到个人设置中填写");
    }

    private static BusinessException configError() {
        return new BusinessException(
                ErrorCode.AI_CREDENTIAL_CONFIG_ERROR, "模型凭据加密配置异常，请联系管理员");
    }

    private static BusinessException platformConfigError(String provider) {
        return new BusinessException(
                ErrorCode.AI_CREDENTIAL_CONFIG_ERROR,
                "平台默认模型 API Key 未配置（" + AiProvider.label(provider)
                        + "），请联系管理员或在个人设置中配置自己的 Key");
    }
}
