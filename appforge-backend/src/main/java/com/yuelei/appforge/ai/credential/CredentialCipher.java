package com.yuelei.appforge.ai.credential;

import com.yuelei.appforge.config.ByokProperties;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

import jakarta.annotation.Resource;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/** 用户 API Key 的 AES-256-GCM 加密；版本写入数据库以便未来轮换算法。 */
@Component
public class CredentialCipher {
    private static final String VERSION = "v1";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Resource private ByokProperties properties;

    public record EncryptedKey(String ciphertext, String nonce, String version) {}

    public EncryptedKey encrypt(String plaintext) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted =
                    cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new EncryptedKey(
                    Base64.getEncoder().encodeToString(encrypted),
                    Base64.getEncoder().encodeToString(iv),
                    VERSION);
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw configError();
        }
    }

    public String decrypt(String ciphertext, String nonce, String version) {
        if (!VERSION.equals(version)) throw configError();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] iv = Base64.getDecoder().decode(nonce);
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(TAG_BITS, iv));
            return new String(
                    cipher.doFinal(Base64.getDecoder().decode(ciphertext)),
                    StandardCharsets.UTF_8);
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw configError();
        }
    }

    public String hint(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) return "";
        String last = apiKey.length() <= 4 ? "" : apiKey.substring(apiKey.length() - 4);
        return apiKey.startsWith("sk-") ? "sk-****" + last : "****" + last;
    }

    public boolean configured() {
        try {
            secretKey();
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    private SecretKeySpec secretKey() {
        String value = properties == null ? null : properties.getMasterKey();
        if (value == null || value.isBlank()) throw configError();
        try {
            byte[] bytes = Base64.getDecoder().decode(value.trim());
            if (bytes.length != KEY_BYTES) throw configError();
            return new SecretKeySpec(bytes, "AES");
        } catch (BusinessException error) {
            throw error;
        } catch (IllegalArgumentException error) {
            throw configError();
        }
    }

    private static BusinessException configError() {
        return new BusinessException(
                ErrorCode.AI_CREDENTIAL_CONFIG_ERROR, "模型凭据加密配置异常，请联系管理员");
    }
}
