package com.yuelei.appforge.ai.credential;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

import jakarta.annotation.Resource;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 用户当前选择的 Provider；只影响之后启动的任务。 */
@Service
public class AiProviderPreferenceService {
    @Resource private JdbcTemplate jdbcTemplate;

    /** 未显式选择时返回 null。 */
    public String find(long userId) {
        try {
            List<String> providers =
                    jdbcTemplate.query(
                            "SELECT provider FROM user_ai_preference WHERE userId=?",
                            (rs, rowNum) -> rs.getString(1),
                            userId);
            return providers.isEmpty() ? null : providers.getFirst();
        } catch (DataAccessException unavailable) {
            return null;
        }
    }

    /** 任务解析时使用；老用户和未选择过的用户默认 DeepSeek。 */
    public String selected(long userId) {
        String stored = find(userId);
        return AiProvider.supported(stored) ? stored : AiProvider.DEEPSEEK;
    }

    public void select(long userId, String provider) {
        if (!AiProvider.supported(provider)) {
            throw new BusinessException(
                    ErrorCode.PARAMS_ERROR, "不支持的模型 Provider：" + provider);
        }
        int changed =
                jdbcTemplate.update(
                        "UPDATE user_ai_preference SET provider=?,updateTime=? WHERE userId=?",
                        provider,
                        LocalDateTime.now(),
                        userId);
        if (changed > 0) return;
        try {
            jdbcTemplate.update(
                    "INSERT INTO user_ai_preference(userId,provider,updateTime) VALUES(?,?,?)",
                    userId,
                    provider,
                    LocalDateTime.now());
        } catch (DuplicateKeyException race) {
            jdbcTemplate.update(
                    "UPDATE user_ai_preference SET provider=?,updateTime=? WHERE userId=?",
                    provider,
                    LocalDateTime.now(),
                    userId);
        }
    }

    public void clear(long userId) {
        jdbcTemplate.update("DELETE FROM user_ai_preference WHERE userId=?", userId);
    }
}
