package com.yuelei.appforge.ai.credential;

import jakarta.annotation.Resource;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/** 用户模型凭据表的数据访问；保存时只写密文、nonce 和掩码。 */
@Repository
public class AiCredentialRepository {
    @Resource private JdbcTemplate jdbcTemplate;

    public record Row(
            long id,
            long userId,
            String provider,
            String ciphertext,
            String nonce,
            String cipherVersion,
            String keyHint,
            boolean enabled,
            long version,
            LocalDateTime lastVerifiedTime,
            LocalDateTime updatedTime) {}

    public Row find(long userId, String provider) {
        List<Row> rows =
                jdbcTemplate.query(
                        "SELECT id,userId,provider,apiKeyCiphertext,apiKeyNonce,cipherVersion,"
                                + "keyHint,enabled,version,lastVerifiedTime,updateTime"
                                + " FROM user_ai_credential WHERE userId=? AND provider=?",
                        (rs, n) ->
                                new Row(
                                        rs.getLong(1),
                                        rs.getLong(2),
                                        rs.getString(3),
                                        rs.getString(4),
                                        rs.getString(5),
                                        rs.getString(6),
                                        rs.getString(7),
                                        rs.getBoolean(8),
                                        rs.getLong(9),
                                        rs.getTimestamp(10) == null
                                                ? null
                                                : rs.getTimestamp(10).toLocalDateTime(),
                                        rs.getTimestamp(11) == null
                                                ? null
                                                : rs.getTimestamp(11).toLocalDateTime()),
                        userId,
                        provider);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public void upsert(
            long userId,
            String provider,
            String ciphertext,
            String nonce,
            String cipherVersion,
            String keyHint) {
        LocalDateTime now = LocalDateTime.now();
        int changed =
                jdbcTemplate.update(
                        "UPDATE user_ai_credential SET apiKeyCiphertext=?,apiKeyNonce=?,"
                                + "cipherVersion=?,keyHint=?,enabled=1,version=version+1,"
                                + "lastVerifiedTime=NULL,updateTime=? WHERE userId=? AND provider=?",
                        ciphertext,
                        nonce,
                        cipherVersion,
                        keyHint,
                        now,
                        userId,
                        provider);
        if (changed > 0) return;
        try {
            jdbcTemplate.update(
                    "INSERT INTO user_ai_credential(userId,provider,apiKeyCiphertext,apiKeyNonce,"
                            + "cipherVersion,keyHint,enabled,version,createTime,updateTime)"
                            + " VALUES(?,?,?,?,?,?,1,1,?,?)",
                    userId,
                    provider,
                    ciphertext,
                    nonce,
                    cipherVersion,
                    keyHint,
                    now,
                    now);
        } catch (DuplicateKeyException race) {
            jdbcTemplate.update(
                    "UPDATE user_ai_credential SET apiKeyCiphertext=?,apiKeyNonce=?,"
                            + "cipherVersion=?,keyHint=?,enabled=1,version=version+1,"
                            + "lastVerifiedTime=NULL,updateTime=? WHERE userId=? AND provider=?",
                    ciphertext,
                    nonce,
                    cipherVersion,
                    keyHint,
                    now,
                    userId,
                    provider);
        }
    }

    public boolean updateEnabled(long userId, String provider, boolean enabled) {
        return jdbcTemplate.update(
                        "UPDATE user_ai_credential SET enabled=?,version=version+1,updateTime=?"
                                + " WHERE userId=? AND provider=?",
                        enabled,
                        LocalDateTime.now(),
                        userId,
                        provider)
                == 1;
    }

    public boolean delete(long userId, String provider) {
        return jdbcTemplate.update(
                        "DELETE FROM user_ai_credential WHERE userId=? AND provider=?",
                        userId,
                        provider)
                == 1;
    }

    public void markVerified(long userId, String provider) {
        jdbcTemplate.update(
                "UPDATE user_ai_credential SET lastVerifiedTime=?,updateTime=?"
                        + " WHERE userId=? AND provider=?",
                LocalDateTime.now(),
                LocalDateTime.now(),
                userId,
                provider);
    }
}
