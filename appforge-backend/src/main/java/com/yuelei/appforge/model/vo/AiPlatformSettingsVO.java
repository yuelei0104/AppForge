package com.yuelei.appforge.model.vo;

import java.util.List;

/** 管理员可见的模型凭据开关状态。 */
public record AiPlatformSettingsVO(
        boolean byokEnabled,
        boolean platformFallbackEnabled,
        boolean platformKeyConfigured,
        boolean encryptionConfigured,
        String provider,
        String providerLabel,
        String modelName,
        List<ProviderPlatformStatus> providers) {

    public record ProviderPlatformStatus(
            String provider,
            String providerLabel,
            String modelName,
            boolean platformKeyConfigured) {}
}
