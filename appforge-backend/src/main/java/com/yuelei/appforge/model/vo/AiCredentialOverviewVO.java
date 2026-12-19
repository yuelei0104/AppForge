package com.yuelei.appforge.model.vo;

import java.util.List;

/** 用户设置页的多 Provider Key 总览；只包含掩码和状态。 */
public record AiCredentialOverviewVO(
        boolean byokEnabled,
        boolean platformFallbackEnabled,
        boolean encryptionConfigured,
        String selectedProvider,
        List<AiCredentialStatusVO> providers) {}
