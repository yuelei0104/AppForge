-- 第 6 周：源码自愈的修复前/结果快照与中间轮次证据。执行前备份数据库。
CREATE TABLE IF NOT EXISTS app_self_heal_attempt (
  attemptId varchar(36) NOT NULL PRIMARY KEY,
  taskId varchar(64) NOT NULL,
  appId bigint NOT NULL,
  roundNo int NOT NULL,
  fingerprint varchar(512) NOT NULL,
  outcome varchar(32) NOT NULL,
  failureCode varchar(64) NULL,
  failureMessage varchar(1024) NULL,
  changedFiles varchar(1024) NULL,
  changedChars int NULL,
  durationMs bigint NULL,
  outputTokens int NULL,
  inputSnapshot longtext NOT NULL,
  resultSnapshot longtext NULL,
  createTime datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_self_heal_task (taskId, roundNo)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
