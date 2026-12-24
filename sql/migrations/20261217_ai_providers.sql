-- 多 Provider 支持：用户可保存多家 Key，并选择下一次任务使用的 Provider。
USE appforge;

CREATE TABLE IF NOT EXISTS user_ai_preference (
  userId bigint NOT NULL PRIMARY KEY,
  provider varchar(32) NOT NULL,
  updateTime datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 老用户此前只有 DeepSeek Key，迁移后保持 DeepSeek 为当前 Provider。
INSERT IGNORE INTO user_ai_preference(userId, provider, updateTime)
SELECT userId, 'deepseek', NOW()
FROM user_ai_credential
WHERE provider = 'deepseek';
