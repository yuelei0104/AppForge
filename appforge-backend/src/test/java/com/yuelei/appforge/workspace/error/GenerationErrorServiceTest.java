package com.yuelei.appforge.workspace.error;

import static org.junit.jupiter.api.Assertions.*;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.UUID;

class GenerationErrorServiceTest {
    JdbcTemplate jdbc;
    GenerationErrorService service;

    @BeforeEach
    void setup() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute(
                "CREATE TABLE app_generation_error(id bigint auto_increment primary key,"
                        + "taskId varchar(64),appId bigint,userId bigint,category varchar(32),"
                        + "code varchar(64),stage varchar(32),message varchar(1024),"
                        + "file varchar(512),lineNumber int,columnNumber int,snippet text,"
                        + "retryable tinyint,suggestion varchar(1024),logExcerpt text,"
                        + "createTime timestamp)");
        jdbc.execute(
                "CREATE TABLE app_generation_error_log(taskId varchar(64) primary key,"
                        + "appId bigint,log text,createTime timestamp,expiresAt timestamp)");
        service = new GenerationErrorService();
        ReflectionTestUtils.setField(service, "jdbcTemplate", jdbc);
    }

    @Test
    void persistsStructuredErrorRedactsEvidenceAndRetainsFullLogOnlyUntilExpiry() {
        GenerationFailure input =
                new GenerationFailure(
                        null,
                        "SOURCE",
                        "SOURCE_SYNTAX_ERROR",
                        "BUILD",
                        "Vue 源码存在语法错误",
                        "src/App.vue",
                        3,
                        4,
                        "const key = 'sk-1234567890abcdef'",
                        false,
                        "请检查语法后重试");
        String log =
                "build failed\nAuthorization: Bearer abcdefghijklmnopqrstuvwxyz\n"
                        + "api_key=sk-1234567890abcdef\n";
        GenerationFailure saved = service.persist("task-1", 11L, 22L, input, log);
        assertEquals("task-1", saved.taskId());
        assertEquals("SOURCE", saved.category());
        GenerationFailure latest = service.latest(11L);
        assertEquals(saved, latest);
        assertNull(service.latest(999L));

        String full = service.fullLog(11L, "task-1");
        assertNotNull(full);
        assertFalse(full.contains("sk-1234567890abcdef"));
        assertFalse(full.contains("abcdefghijklmnopqrstuvwxyz"));
        assertTrue(full.contains("[REDACTED]"));
        assertNull(service.fullLog(999L, "task-1"));
        assertNull(service.fullLog(11L, "missing-task"));

        String excerpt = jdbc.queryForObject(
                "SELECT logExcerpt FROM app_generation_error WHERE taskId='task-1'", String.class);
        assertNotNull(excerpt);
        assertFalse(excerpt.contains("1234567890abcdef"));
        assertTrue(excerpt.contains("[REDACTED]"));

        jdbc.update(
                "UPDATE app_generation_error_log SET expiresAt=? WHERE taskId='task-1'",
                LocalDateTime.now().minusDays(1));
        assertNull(service.fullLog(11L, "task-1"));
        service.cleanupExpiredLogs();
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM app_generation_error_log", Integer.class));
        assertNotNull(service.latest(11L));
    }

    @Test
    void modelFailureWithoutBuildLogStillPersistsStructuredError() {
        GenerationFailure input =
                new GenerationFailure(
                        "task-2",
                        "MODEL",
                        "MODEL_AUTH_FAILED",
                        "MODEL",
                        "模型 API Key 无效或已失效，请到个人设置中检查",
                        null,
                        null,
                        null,
                        null,
                        false,
                        "请检查 API Key 后重试");
        GenerationFailure saved = service.persist("task-2", 11L, 22L, input, null);
        assertEquals("MODEL_AUTH_FAILED", service.latest(11L).code());
        assertFalse(service.latest(11L).retryable());
        assertNull(service.fullLog(11L, "task-2"));
        assertEquals("task-2", saved.taskId());
    }
}
