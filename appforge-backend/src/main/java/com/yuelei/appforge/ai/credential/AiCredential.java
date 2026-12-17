package com.yuelei.appforge.ai.credential;

/**
 * 任务启动时确定的模型凭据快照。
 *
 * <p>apiKey 禁止进入日志、接口响应或 toString。DeepSeek 的平台兜底继续使用旧共享模型 Bean，
 * 其它 Provider 的平台兜底在快照中携带平台 Key 以构造对应模型。任务运行期间修改、停用或删除
 * 用户 Key 不影响这个快照。</p>
 */
public final class AiCredential {
    private final Long userId;
    private final String provider;
    private final AiCredentialSource source;
    private final long version;
    private final String apiKey;
    private final String keyHint;

    private AiCredential(
            Long userId,
            String provider,
            AiCredentialSource source,
            long version,
            String apiKey,
            String keyHint) {
        this.userId = userId;
        this.provider = provider;
        this.source = source;
        this.version = version;
        this.apiKey = apiKey;
        this.keyHint = keyHint;
    }

    public static AiCredential user(
            Long userId, String provider, long version, String apiKey, String keyHint) {
        return new AiCredential(
                userId, provider, AiCredentialSource.USER, version, apiKey, keyHint);
    }

    public static AiCredential platform(Long userId) {
        return platform(userId, AiProvider.DEEPSEEK);
    }

    public static AiCredential platform(Long userId, String provider) {
        return platform(userId, provider, null);
    }

    public static AiCredential platform(Long userId, String provider, String apiKey) {
        return new AiCredential(
                userId,
                provider,
                AiCredentialSource.PLATFORM,
                0,
                apiKey,
                null);
    }

    public Long userId() {
        return userId;
    }

    public String provider() {
        return provider;
    }

    public AiCredentialSource source() {
        return source;
    }

    public long version() {
        return version;
    }

    public String apiKey() {
        return apiKey;
    }

    public String keyHint() {
        return keyHint;
    }

    public boolean isUser() {
        return source == AiCredentialSource.USER;
    }

    /** 是否有独立的 Provider Key；DeepSeek 平台兜底继续使用旧的共享模型 Bean。 */
    public boolean usesProviderModel() {
        return apiKey != null && !apiKey.isBlank();
    }

    public String sourceLabel() {
        if (isUser()) {
            return keyHint == null || keyHint.isBlank()
                    ? "我的 API Key"
                    : "我的 API Key（" + keyHint + "）";
        }
        return "平台默认 API Key";
    }

    public String cacheKey() {
        return "user:" + userId + ":" + provider + ":" + source + ":" + version;
    }

    @Override
    public String toString() {
        return "AiCredential{userId="
                + userId
                + ", provider="
                + provider
                + ", source="
                + source
                + ", version="
                + version
                + ", keyHint="
                + keyHint
                + "}";
    }
}
