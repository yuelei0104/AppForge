-- 第 7 周：稳定版本身份、生成租约与持久化取消请求。
-- 版本目录仍为 code_versions/{appId}/v{versionNo}，versionId 只映射现有记录。
ALTER TABLE app
  ADD COLUMN generationOwner varchar(128) NOT NULL DEFAULT '',
  ADD COLUMN leaseGeneration bigint NOT NULL DEFAULT 0,
  ADD COLUMN leaseUntil datetime(3) NULL,
  ADD COLUMN cancelRequested tinyint NOT NULL DEFAULT 0;

ALTER TABLE app_version ADD COLUMN versionId varchar(36) NULL;
UPDATE app_version SET versionId=UUID() WHERE versionId IS NULL OR versionId='';
ALTER TABLE app_version MODIFY COLUMN versionId varchar(36) NOT NULL;
ALTER TABLE app_version ADD UNIQUE KEY uk_app_version_id(versionId);
