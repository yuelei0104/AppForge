-- 第 5 周：生成错误诊断与受限构建日志。执行前备份数据库。
CREATE TABLE IF NOT EXISTS app_generation_error (
  id bigint NOT NULL AUTO_INCREMENT PRIMARY KEY,
  taskId varchar(64) NOT NULL,
  appId bigint NOT NULL,
  userId bigint NOT NULL,
  category varchar(32) NOT NULL,
  code varchar(64) NOT NULL,
  stage varchar(32) NOT NULL,
  message varchar(1024) NOT NULL,
  file varchar(512) NULL,
  lineNumber int NULL,
  columnNumber int NULL,
  snippet text NULL,
  retryable tinyint(1) NOT NULL DEFAULT 0,
  suggestion varchar(1024) NULL,
  logExcerpt mediumtext NULL,
  createTime datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_generation_error_task (taskId),
  KEY idx_generation_error_app (appId, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS app_generation_error_log (
  taskId varchar(64) NOT NULL PRIMARY KEY,
  appId bigint NOT NULL,
  log longtext NOT NULL,
  createTime datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  expiresAt datetime NOT NULL,
  KEY idx_generation_error_log_expiry (expiresAt)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
