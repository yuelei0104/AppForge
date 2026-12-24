package com.yuelei.appforge.ai.credential;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

import jakarta.annotation.Resource;

import lombok.extern.slf4j.Slf4j;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 管理员可动态修改的少量全局设置；缺失表时按安全默认值处理。 */
@Slf4j
@Service
public class SystemSettingService {
    public static final String PLATFORM_FALLBACK_KEY = "byok.platformFallbackEnabled";

    @Resource private JdbcTemplate jdbcTemplate;

    public boolean platformFallbackEnabled() {
        try {
            List<String> values =
                    jdbcTemplate.query(
                            "SELECT settingValue FROM system_setting WHERE settingKey=?",
                            (rs, n) -> rs.getString(1),
                            PLATFORM_FALLBACK_KEY);
            return values.isEmpty() || !"false".equalsIgnoreCase(values.getFirst());
        } catch (DataAccessException unavailable) {
            log.warn("读取系统设置失败，按默认开启平台 Key 兜底处理");
            return true;
        }
    }

    public void setPlatformFallbackEnabled(boolean enabled) {
        try {
            int changed =
                    jdbcTemplate.update(
                            "UPDATE system_setting SET settingValue=?,updateTime=? WHERE settingKey=?",
                            String.valueOf(enabled),
                            LocalDateTime.now(),
                            PLATFORM_FALLBACK_KEY);
            if (changed == 0) {
                try {
                    jdbcTemplate.update(
                            "INSERT INTO system_setting(settingKey,settingValue,updateTime)"
                                    + " VALUES(?,?,?)",
                            PLATFORM_FALLBACK_KEY,
                            String.valueOf(enabled),
                            LocalDateTime.now());
                } catch (DuplicateKeyException race) {
                    jdbcTemplate.update(
                            "UPDATE system_setting SET settingValue=?,updateTime=? WHERE settingKey=?",
                            String.valueOf(enabled),
                            LocalDateTime.now(),
                            PLATFORM_FALLBACK_KEY);
                }
            }
        } catch (DataAccessException unavailable) {
            log.warn("保存系统设置失败", unavailable);
            throw new BusinessException(
                    ErrorCode.AI_CREDENTIAL_CONFIG_ERROR,
                    "系统设置表尚未初始化，请先执行模型凭据迁移脚本");
        }
    }
}
