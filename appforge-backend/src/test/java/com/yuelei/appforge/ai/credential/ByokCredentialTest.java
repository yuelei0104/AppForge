package com.yuelei.appforge.ai.credential;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.yuelei.appforge.ai.AiModelFactory;
import com.yuelei.appforge.config.ByokProperties;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;
import com.yuelei.appforge.model.vo.AiCredentialOverviewVO;
import com.yuelei.appforge.model.vo.AiCredentialStatusVO;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

class ByokCredentialTest {
    JdbcTemplate jdbc;
    ByokProperties properties;
    CredentialCipher cipher;
    AiCredentialRepository repository;
    SystemSettingService settings;
    AiModelFactory models;
    AiProviderCatalog catalog;
    AiProviderPreferenceService preference;
    AiCredentialService service;
    AiCredentialResolver resolver;

    @BeforeEach
    void setup() {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute(
                "CREATE TABLE user_ai_credential(id bigint auto_increment primary key,"
                        + "userId bigint not null,provider varchar(32) not null,"
                        + "apiKeyCiphertext text not null,apiKeyNonce varchar(64) not null,"
                        + "cipherVersion varchar(16) not null default 'v1',"
                        + "keyHint varchar(32) not null default '',"
                        + "enabled tinyint not null default 1,version bigint not null default 1,"
                        + "lastVerifiedTime timestamp null,"
                        + "createTime timestamp default current_timestamp,"
                        + "updateTime timestamp default current_timestamp,"
                        + "UNIQUE(userId,provider))");
        jdbc.execute(
                "CREATE TABLE system_setting(settingKey varchar(128) primary key,"
                        + "settingValue varchar(512) not null,"
                        + "updateTime timestamp default current_timestamp)");
        jdbc.execute(
                "CREATE TABLE user_ai_preference(userId bigint primary key,"
                        + "provider varchar(32) not null,"
                        + "updateTime timestamp default current_timestamp)");
        jdbc.update(
                "INSERT INTO system_setting(settingKey,settingValue) VALUES(?,?)",
                SystemSettingService.PLATFORM_FALLBACK_KEY,
                "true");

        properties = new ByokProperties();
        byte[] master = new byte[32];
        new SecureRandom().nextBytes(master);
        properties.setMasterKey(Base64.getEncoder().encodeToString(master));

        cipher = new CredentialCipher();
        ReflectionTestUtils.setField(cipher, "properties", properties);
        repository = new AiCredentialRepository();
        ReflectionTestUtils.setField(repository, "jdbcTemplate", jdbc);
        settings = new SystemSettingService();
        ReflectionTestUtils.setField(settings, "jdbcTemplate", jdbc);
        preference = new AiProviderPreferenceService();
        ReflectionTestUtils.setField(preference, "jdbcTemplate", jdbc);
        catalog = new AiProviderCatalog();
        ReflectionTestUtils.setField(catalog, "deepseekBaseUrl", "https://api.deepseek.com");
        ReflectionTestUtils.setField(catalog, "deepseekModelName", "deepseek-flash");
        ReflectionTestUtils.setField(catalog, "qwenBaseUrl", "https://dashscope.example/v1");
        ReflectionTestUtils.setField(catalog, "qwenModelName", "qwen-plus");
        ReflectionTestUtils.setField(catalog, "qwenStreamingMaxTokens", 8192);
        ReflectionTestUtils.setField(catalog, "openaiBaseUrl", "https://api.openai.com/v1");
        ReflectionTestUtils.setField(catalog, "openaiModelName", "gpt-4o-mini");
        ReflectionTestUtils.setField(catalog, "openaiStreamingMaxTokens", 8192);
        models = mock(AiModelFactory.class);
        when(models.platformKeysConfigured()).thenReturn(true);
        when(models.platformKeysConfigured(anyString())).thenReturn(true);
        when(models.platformApiKey(anyString())).thenReturn("sk-platform-12345678");
        when(models.chatModelName()).thenReturn("deepseek-flash");
        when(models.testConnection(anyString(), anyString()))
                .thenReturn(new AiModelFactory.TestResult(true, "连接成功"));

        service = new AiCredentialService();
        ReflectionTestUtils.setField(service, "repository", repository);
        ReflectionTestUtils.setField(service, "cipher", cipher);
        ReflectionTestUtils.setField(service, "properties", properties);
        ReflectionTestUtils.setField(service, "settings", settings);
        ReflectionTestUtils.setField(service, "models", models);
        ReflectionTestUtils.setField(service, "catalog", catalog);
        ReflectionTestUtils.setField(service, "preference", preference);

        resolver = new AiCredentialResolver();
        ReflectionTestUtils.setField(resolver, "repository", repository);
        ReflectionTestUtils.setField(resolver, "cipher", cipher);
        ReflectionTestUtils.setField(resolver, "properties", properties);
        ReflectionTestUtils.setField(resolver, "settings", settings);
        ReflectionTestUtils.setField(resolver, "models", models);
        ReflectionTestUtils.setField(resolver, "preference", preference);
    }

    @Test
    void saveEncryptsAndReturnsOnlyTheMaskedHint() {
        String key = "sk-test-1234567890";
        AiCredentialStatusVO status = service.save(100L, key);
        assertTrue(status.configured());
        assertTrue(status.enabled());
        assertEquals("sk-****7890", status.apiKeyHint());
        assertEquals("USER", status.effectiveSource());
        assertEquals(1, status.version());

        String stored =
                jdbc.queryForObject(
                        "SELECT apiKeyCiphertext FROM user_ai_credential WHERE userId=?",
                        String.class,
                        100L);
        assertNotEquals(key, stored);
        assertFalse(stored.contains(key));
        assertTrue(cipher.configured());
        AiCredential credential = resolver.resolve(100L);
        assertEquals(AiCredentialSource.USER, credential.source());
        assertEquals(key, credential.apiKey());
        assertFalse(credential.toString().contains(key));
    }

    @Test
    void updateInvalidatesNextTaskAndLeavesRunningSnapshotUnchanged() {
        AiCredentialStatusVO first = service.save(100L, "sk-first-12345678");
        assertEquals(1, first.version());
        AiCredential running = resolver.resolve(100L);
        AiCredentialStatusVO second = service.save(100L, "sk-second-87654321");
        assertEquals(2, second.version());
        AiCredential next = resolver.resolve(100L);
        assertEquals("sk-second-87654321", next.apiKey());
        assertNotEquals(running.version(), next.version());
        assertEquals("sk-first-12345678", running.apiKey());
    }

    @Test
    void disabledKeyUsesPlatformOnlyWhenAdminFallbackIsEnabled() {
        service.save(100L, "sk-test-1234567890");
        service.setEnabled(100L, false);
        assertTrue(resolver.resolve(100L).source() == AiCredentialSource.PLATFORM);

        settings.setPlatformFallbackEnabled(false);
        BusinessException required =
                assertThrows(BusinessException.class, () -> resolver.resolve(100L));
        assertEquals(ErrorCode.AI_CREDENTIAL_REQUIRED.getCode(), required.getCode());
    }

    @Test
    void noKeyRequiresPersonalKeyWhenFallbackIsDisabled() {
        settings.setPlatformFallbackEnabled(false);
        BusinessException required =
                assertThrows(BusinessException.class, () -> resolver.resolve(100L));
        assertEquals(ErrorCode.AI_CREDENTIAL_REQUIRED.getCode(), required.getCode());
        assertTrue(required.getMessage().contains("个人设置"));
    }

    @Test
    void corruptCiphertextIsAConfigErrorAndNeverFallsBack() {
        service.save(100L, "sk-test-1234567890");
        jdbc.update(
                "UPDATE user_ai_credential SET apiKeyCiphertext=? WHERE userId=?",
                "not-a-valid-ciphertext",
                100L);
        BusinessException error =
                assertThrows(BusinessException.class, () -> resolver.resolve(100L));
        assertEquals(ErrorCode.AI_CREDENTIAL_CONFIG_ERROR.getCode(), error.getCode());
    }

    @Test
    void missingMasterKeyFailsOnlyWhenUsingTheStoredKey() {
        service.save(100L, "sk-test-1234567890");
        properties.setMasterKey(null);
        BusinessException error =
                assertThrows(BusinessException.class, () -> resolver.resolve(100L));
        assertEquals(ErrorCode.AI_CREDENTIAL_CONFIG_ERROR.getCode(), error.getCode());
        AiCredentialStatusVO status = service.status(100L);
        assertEquals("ERROR", status.effectiveSource());
        assertFalse(status.encryptionConfigured());
    }

    @Test
    void deletionSwitchesNextTaskBackToPlatformIfAllowed() {
        service.save(100L, "sk-test-1234567890");
        service.delete(100L);
        assertEquals(AiCredentialSource.PLATFORM, resolver.resolve(100L).source());
        assertEquals(0, service.status(100L).version());
    }

    @Test
    void testingStoredKeyMarksVerifiedButInputTestDoesNotPersist() {
        service.save(100L, "sk-test-1234567890");
        assertEquals("连接成功", service.test(100L, null).message());
        assertNotNull(service.status(100L).lastVerifiedTime());
        service.test(100L, "sk-temp-12345678");
        verify(models, times(2)).testConnection(eq(AiProvider.DEEPSEEK), anyString());
    }

    @Test
    void multipleKeysAreSavedAndTheSelectedProviderIsUsedByNewTasks() {
        service.save(100L, AiProvider.DEEPSEEK, "sk-deep-12345678");
        AiCredentialOverviewVO afterDeepSeek = service.overview(100L);
        assertEquals(AiProvider.DEEPSEEK, afterDeepSeek.selectedProvider());
        assertEquals(3, afterDeepSeek.providers().size());

        service.save(100L, AiProvider.QWEN, "sk-qwen-12345678");
        service.save(100L, AiProvider.OPENAI, "sk-openai-12345678");
        AiCredentialOverviewVO overview = service.overview(100L);
        assertEquals(AiProvider.DEEPSEEK, overview.selectedProvider());
        assertEquals(3, overview.providers().stream().filter(AiCredentialStatusVO::configured).count());

        service.select(100L, AiProvider.QWEN);
        assertEquals(AiProvider.QWEN, service.overview(100L).selectedProvider());
        assertEquals("sk-qwen-12345678", resolver.resolve(100L).apiKey());
        assertEquals(AiProvider.QWEN, resolver.resolve(100L).provider());

        service.select(100L, AiProvider.OPENAI);
        assertEquals("sk-openai-12345678", resolver.resolve(100L).apiKey());
    }

    @Test
    void savingKeysDoesNotChangeSelectionUntilTheUserSelectsOne() {
        service.save(100L, AiProvider.QWEN, "sk-qwen-12345678");
        assertEquals(AiProvider.DEEPSEEK, service.overview(100L).selectedProvider());
        service.select(100L, AiProvider.QWEN);
        assertEquals(AiProvider.QWEN, service.overview(100L).selectedProvider());
        service.save(100L, AiProvider.OPENAI, "sk-openai-12345678");
        assertEquals(AiProvider.QWEN, service.overview(100L).selectedProvider());
    }

    @Test
    void qwenUsesItsOwnPlatformFallbackAndNeverDeepSeek() {
        service.save(100L, AiProvider.QWEN, "sk-qwen-12345678");
        service.select(100L, AiProvider.QWEN);
        service.setEnabled(100L, AiProvider.QWEN, false);
        assertTrue(settings.platformFallbackEnabled());
        assertEquals("PLATFORM", service.status(100L, AiProvider.QWEN).effectiveSource());
        assertTrue(service.status(100L, AiProvider.QWEN).platformFallbackSupported());

        AiCredential fallback = resolver.resolve(100L);
        assertEquals(AiCredentialSource.PLATFORM, fallback.source());
        assertEquals(AiProvider.QWEN, fallback.provider());
        assertEquals("sk-platform-12345678", fallback.apiKey());
        assertTrue(fallback.usesProviderModel());

        AiCredentialStatusVO deepseek = service.status(100L, AiProvider.DEEPSEEK);
        assertTrue(deepseek.platformFallbackSupported());
        assertEquals("PLATFORM", deepseek.effectiveSource());
    }

    @Test
    void providerCanBeSelectedWithoutAPersonalKeyWhenItsPlatformKeyExists() {
        assertEquals("PLATFORM", service.status(100L, AiProvider.QWEN).effectiveSource());
        service.select(100L, AiProvider.QWEN);
        assertEquals(AiProvider.QWEN, service.overview(100L).selectedProvider());
        AiCredential fallback = resolver.resolve(100L);
        assertEquals(AiCredentialSource.PLATFORM, fallback.source());
        assertEquals(AiProvider.QWEN, fallback.provider());
        assertEquals("sk-platform-12345678", fallback.apiKey());
    }

    @Test
    void providerWithoutPlatformKeyCannotFallbackOrBeSelected() {
        when(models.platformKeysConfigured(AiProvider.QWEN)).thenReturn(false);
        AiCredentialStatusVO status = service.status(100L, AiProvider.QWEN);
        assertEquals("NONE", status.effectiveSource());
        assertFalse(status.platformKeyConfigured());
        BusinessException resolverError =
                assertThrows(
                        BusinessException.class,
                        () -> resolver.resolve(100L, AiProvider.QWEN));
        assertEquals(ErrorCode.AI_CREDENTIAL_CONFIG_ERROR.getCode(), resolverError.getCode());
        BusinessException selectError =
                assertThrows(
                        BusinessException.class,
                        () -> service.select(100L, AiProvider.QWEN));
        assertEquals(ErrorCode.AI_CREDENTIAL_REQUIRED.getCode(), selectError.getCode());
    }
}
