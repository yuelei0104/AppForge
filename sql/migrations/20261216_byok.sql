-- 在已有 appforge 库执行；用户自带模型 Key 与管理员平台 Key 兜底开关。
USE appforge;

CREATE TABLE IF NOT EXISTS user_ai_credential (
  id bigint NOT NULL AUTO_INCREMENT PRIMARY KEY,
  userId bigint NOT NULL,
  provider varchar(32) NOT NULL,
  apiKeyCiphertext text NOT NULL,
  apiKeyNonce varchar(64) NOT NULL,
  cipherVersion varchar(16) NOT NULL DEFAULT 'v1',
  keyHint varchar(32) NOT NULL DEFAULT '',
  enabled tinyint NOT NULL DEFAULT 1,
  version bigint NOT NULL DEFAULT 1,
  lastVerifiedTime datetime NULL,
  createTime datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updateTime datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_provider (userId, provider)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS system_setting (
  settingKey varchar(128) NOT NULL PRIMARY KEY,
  settingValue varchar(512) NOT NULL,
  updateTime datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO system_setting(settingKey,settingValue,updateTime)
VALUES ('byok.platformFallbackEnabled','true',NOW())
ON DUPLICATE KEY UPDATE settingKey=settingKey;
