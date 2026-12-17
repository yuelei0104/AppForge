package com.yuelei.appforge.model.vo;

import java.time.LocalDateTime;

/** 用户设置页可见的 BYOK 状态；不包含完整 Key。 */
public record AiCredentialStatusVO(
        boolean byokEnabled,
        boolean platformFallbackEnabled,
        boolean platformKeyConfigured,
        boolean platformFallbackSupported,
        boolean encryptionConfigured,
        boolean configured,
        boolean enabled,
        String provider,
        String providerLabel,
        String modelName,
        String apiKeyHint,
        long version,
        LocalDateTime updatedTime,
        LocalDateTime lastVerifiedTime,
        String effectiveSource,
        String effectiveSourceLabel,
        String notice) {}
