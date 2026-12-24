package com.yuelei.appforge.ai.credential;

import com.yuelei.appforge.ai.AiModelFactory;
import com.yuelei.appforge.config.ByokProperties;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;
import com.yuelei.appforge.model.vo.AiCredentialOverviewVO;
import com.yuelei.appforge.model.vo.AiCredentialStatusVO;
import com.yuelei.appforge.model.vo.AiPlatformSettingsVO;

import jakarta.annotation.Resource;

import org.springframework.stereotype.Service;

import java.util.List;

/** 用户 BYOK 配置的保存、测试与状态读取；完整 Key 只进入加密逻辑和测试请求。 */
@Service
public class AiCredentialService {
    @Resource private AiCredentialRepository repository;
    @Resource private CredentialCipher cipher;
    @Resource private ByokProperties properties;
    @Resource private SystemSettingService settings;
    @Resource private AiModelFactory models;
    @Resource private AiProviderCatalog catalog;
    @Resource private AiProviderPreferenceService preference;

    public AiCredentialOverviewVO overview(long userId) {
        List<AiCredentialStatusVO> providers =
                AiProvider.ORDER.stream().map(provider -> status(userId, provider)).toList();
        return new AiCredentialOverviewVO(
                properties.isEnabled(),
                settings.platformFallbackEnabled(),
                cipher.configured(),
                preference.selected(userId),
                providers);
    }

    /** 兼容旧接口：返回当前选中 Provider 的状态。 */
    public AiCredentialStatusVO status(long userId) {
        return status(userId, preference.selected(userId));
    }

    public AiCredentialStatusVO status(long userId, String provider) {
        requireProvider(provider);
        AiCredentialRepository.Row row = repository.find(userId, provider);
        boolean fallbackSupported = catalog.platformFallbackSupported(provider);
        boolean fallback = settings.platformFallbackEnabled();
        boolean platformReady = fallbackSupported && models.platformKeysConfigured(provider);
        boolean encryptionReady = cipher.configured();
        String effective = "NONE";
        String notice = "";
        if (properties.isEnabled() && row != null && row.enabled()) {
            try {
                cipher.decrypt(row.ciphertext(), row.nonce(), row.cipherVersion());
                effective = "USER";
            } catch (RuntimeException unavailable) {
                effective = "ERROR";
                notice = "已保存的 API Key 无法解密，请联系管理员检查主密钥配置";
            }
        } else if (!properties.isEnabled()) {
            if (fallback && platformReady) {
                effective = "PLATFORM";
                notice = "管理员已关闭 BYOK，本次使用平台默认 Key";
            } else if (fallback) {
                notice = "BYOK 已关闭，且平台默认 Key 未配置";
            } else {
                notice = "BYOK 已关闭，且平台默认 Key 未开启";
            }
        } else if (fallback && platformReady) {
            effective = "PLATFORM";
        } else if (fallback) {
            notice = "平台默认模型 Key 未配置，请联系管理员";
        } else if (row != null) {
            notice = "我的 " + label(provider) + " API Key 已停用，且平台默认 Key 未开启";
        } else {
            notice =
                    AiProvider.DEEPSEEK.equals(provider)
                            ? "尚未配置模型 API Key，请填写后保存"
                            : "尚未配置 " + label(provider) + " 的个人 API Key";
        }
        return new AiCredentialStatusVO(
                properties.isEnabled(),
                fallback,
                platformReady,
                fallbackSupported,
                encryptionReady,
                row != null,
                row != null && row.enabled(),
                provider,
                label(provider),
                modelName(provider),
                row == null ? "" : row.keyHint(),
                row == null ? 0 : row.version(),
                row == null ? null : row.updatedTime(),
                row == null ? null : row.lastVerifiedTime(),
                effective,
                sourceLabel(effective),
                notice);
    }

    /** 兼容旧单 Provider 调用。 */
    public AiCredentialStatusVO save(long userId, String apiKey) {
        return save(userId, AiProvider.DEEPSEEK, apiKey);
    }

    public AiCredentialStatusVO save(long userId, String provider, String apiKey) {
        requireProvider(provider);
        String key = validateKey(apiKey);
        CredentialCipher.EncryptedKey encrypted = cipher.encrypt(key);
        repository.upsert(
                userId,
                provider,
                encrypted.ciphertext(),
                encrypted.nonce(),
                encrypted.version(),
                cipher.hint(key));
        return status(userId, provider);
    }

    /** 兼容旧单 Provider 调用。 */
    public AiCredentialStatusVO setEnabled(long userId, Boolean enabled) {
        return setEnabled(userId, AiProvider.DEEPSEEK, enabled);
    }

    public AiCredentialStatusVO setEnabled(long userId, String provider, Boolean enabled) {
        requireProvider(provider);
        if (enabled == null)
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "启用状态不能为空");
        AiCredentialRepository.Row row = repository.find(userId, provider);
        if (row == null)
            throw new BusinessException(
                    ErrorCode.PARAMS_ERROR, "尚未保存 " + AiProvider.label(provider) + " API Key");
        if (enabled) cipher.decrypt(row.ciphertext(), row.nonce(), row.cipherVersion());
        if (!repository.updateEnabled(userId, provider, enabled))
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "更新 Key 状态失败，请重试");
        return status(userId, provider);
    }

    /** 兼容旧单 Provider 调用。 */
    public AiCredentialStatusVO delete(long userId) {
        return delete(userId, AiProvider.DEEPSEEK);
    }

    public AiCredentialStatusVO delete(long userId, String provider) {
        requireProvider(provider);
        String selected = preference.selected(userId);
        repository.delete(userId, provider);
        if (provider.equals(selected)) {
            preference.clear(userId);
        }
        return status(userId, provider);
    }

    public AiCredentialOverviewVO select(long userId, String provider) {
        requireProvider(provider);
        String effective = status(userId, provider).effectiveSource();
        if (!"USER".equals(effective) && !"PLATFORM".equals(effective)) {
            throw new BusinessException(
                    ErrorCode.AI_CREDENTIAL_REQUIRED,
                    "当前 Provider 没有可用的个人 Key 或平台兜底");
        }
        preference.select(userId, provider);
        return overview(userId);
    }

    /** 兼容旧单 Provider 调用。 */
    public AiModelFactory.TestResult test(long userId, String apiKeyOverride) {
        return test(userId, AiProvider.DEEPSEEK, apiKeyOverride);
    }

    public AiModelFactory.TestResult test(
            long userId, String provider, String apiKeyOverride) {
        requireProvider(provider);
        boolean storedKey = apiKeyOverride == null || apiKeyOverride.isBlank();
        String key;
        if (storedKey) {
            AiCredentialRepository.Row row = repository.find(userId, provider);
            if (row == null)
                throw new BusinessException(
                        ErrorCode.AI_CREDENTIAL_REQUIRED,
                        "尚未保存 " + AiProvider.label(provider) + " API Key");
            key = cipher.decrypt(row.ciphertext(), row.nonce(), row.cipherVersion());
        } else {
            key = validateKey(apiKeyOverride);
        }
        AiModelFactory.TestResult result = models.testConnection(provider, key);
        if (result.ok() && storedKey) repository.markVerified(userId, provider);
        return result;
    }

    public AiPlatformSettingsVO adminSettings() {
        List<AiPlatformSettingsVO.ProviderPlatformStatus> providers =
                AiProvider.ORDER.stream()
                        .map(
                                provider ->
                                        new AiPlatformSettingsVO.ProviderPlatformStatus(
                                                provider,
                                                label(provider),
                                                modelName(provider),
                                                models.platformKeysConfigured(provider)))
                        .toList();
        return new AiPlatformSettingsVO(
                properties.isEnabled(),
                settings.platformFallbackEnabled(),
                models.platformKeysConfigured(),
                cipher.configured(),
                AiProvider.DEEPSEEK,
                AiProvider.label(AiProvider.DEEPSEEK),
                models.chatModelName(),
                providers);
    }

    public AiPlatformSettingsVO setPlatformFallbackEnabled(boolean enabled) {
        settings.setPlatformFallbackEnabled(enabled);
        return adminSettings();
    }

    private static String requireProvider(String provider) {
        if (!AiProvider.supported(provider)) {
            throw new BusinessException(
                    ErrorCode.PARAMS_ERROR, "不支持的模型 Provider：" + provider);
        }
        return provider;
    }

    private String label(String provider) {
        return AiProvider.label(provider);
    }

    private String modelName(String provider) {
        return AiProvider.DEEPSEEK.equals(provider)
                ? models.chatModelName()
                : catalog.modelName(provider);
    }

    private static String validateKey(String value) {
        String key = value == null ? "" : value.trim();
        if (key.length() < 8 || key.length() > 512 || key.chars().anyMatch(Character::isWhitespace)
                || key.chars().anyMatch(Character::isISOControl))
            throw new BusinessException(
                    ErrorCode.PARAMS_ERROR,
                    "模型 API Key 格式无效，请检查后重新填写");
        return key;
    }

    private static String sourceLabel(String source) {
        return switch (source) {
            case "USER" -> "我的 API Key";
            case "PLATFORM" -> "平台默认 API Key";
            case "ERROR" -> "凭据配置异常";
            default -> "未配置可用 Key";
        };
    }
}
