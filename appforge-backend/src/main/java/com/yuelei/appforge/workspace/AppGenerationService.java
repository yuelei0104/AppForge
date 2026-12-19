package com.yuelei.appforge.workspace;

import com.yuelei.appforge.ai.model.*;
import com.yuelei.appforge.ai.credential.AiCredential;
import com.yuelei.appforge.core.AiCodeGeneratorFacade;
import com.yuelei.appforge.core.parser.CodeParserExecutor;
import com.yuelei.appforge.exception.*;
import com.yuelei.appforge.model.entity.*;
import com.yuelei.appforge.model.enums.CodeGenTypeEnum;
import com.yuelei.appforge.monitor.MonitorContext;
import com.yuelei.appforge.monitor.MonitorContextHolder;
import com.yuelei.appforge.service.AiResponseCacheService;
import com.yuelei.appforge.workspace.error.*;
import com.yuelei.appforge.workspace.vue.*;

import jakarta.annotation.Resource;

import lombok.extern.slf4j.Slf4j;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import reactor.core.publisher.*;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

@Service
@Slf4j
public class AppGenerationService {
    private static final String INSTANCE_ID = UUID.randomUUID().toString().substring(0, 8);
    @Resource private JdbcTemplate jdbcTemplate;
    @Resource private AppWorkspaceService workspace;
    @Resource private AiCodeGeneratorFacade generator;
    @Resource private VueProjectRunner projectRunner;
    @Resource private AiResponseCacheService aiResponseCache;
    @Resource private GenerationErrorService generationErrors;
    @Value("${appforge.generation.lease-seconds:90}")
    private long leaseSeconds = 90;

    private final ScheduledExecutorService leaseScheduler =
            Executors.newSingleThreadScheduledExecutor(
                    runnable -> {
                        Thread thread = new Thread(runnable, "appforge-generation-lease");
                        thread.setDaemon(true);
                        return thread;
                    });
    private final Map<Long, Job> jobs = new ConcurrentHashMap<>();

    private static final class Job {
        final String token = UUID.randomUUID().toString();
        final Sinks.One<String> stop = Sinks.one();
        final AtomicBoolean stopped = new AtomicBoolean();
        final StringBuilder code = new StringBuilder();
        long leaseGeneration;
        int baseVersion;
        String owner;
        ScheduledFuture<?> heartbeat;
        ProjectTask project;
        GenerationMode mode;
        AiCredential credential;
        Long userId;
        boolean claimed;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterrupted() {
        jdbcTemplate.update(
                "UPDATE app SET"
                    + " generationStatus='FAILED',generationError='服务重启中断了生成，请重新生成',"
                    + "generationToken='',generationOwner='',leaseUntil=NULL,cancelRequested=0"
                    + " WHERE generationStatus='GENERATING' AND (leaseUntil IS NULL OR leaseUntil<=NOW())");
    }

    private LocalDateTime dbNow() {
        return jdbcTemplate.queryForObject("SELECT NOW()", LocalDateTime.class);
    }

    /** 原子认领：过期租约先判中断；状态条件、递增租约代次和基础版本共同防止并发提交。 */
    private void claim(long id, int baseline, Job job) {
        LocalDateTime now = dbNow();
        jdbcTemplate.update(
                "UPDATE app SET generationStatus='FAILED',"
                        + "generationError='任务租约已过期，请重新生成',generationToken='',"
                        + "generationOwner='',leaseUntil=NULL,cancelRequested=0,updateTime=?"
                        + " WHERE id=? AND generationStatus='GENERATING'"
                        + " AND (leaseUntil IS NULL OR leaseUntil<=?)",
                now,
                id,
                now);
        int changed =
                jdbcTemplate.update(
                        "UPDATE app SET"
                                + " generationStatus='GENERATING',generationToken=?,"
                                + "generationOwner=?,leaseGeneration=leaseGeneration+1,"
                                + "leaseUntil=?,generationError='',cancelRequested=0,updateTime=?"
                                + " WHERE id=? AND isDelete=0 AND generationStatus<>'GENERATING'"
                                + " AND currentVersion=?",
                        job.token,
                        INSTANCE_ID,
                        now.plusSeconds(Math.max(1, leaseSeconds)),
                        now,
                        id,
                        baseline);
        ThrowUtils.throwIf(changed != 1, ErrorCode.OPERATION_ERROR, "该应用正在生成，请刷新状态");
        job.claimed = true;
        job.owner = INSTANCE_ID;
        job.baseVersion = baseline;
        job.leaseGeneration =
                Objects.requireNonNull(
                        jdbcTemplate.queryForObject(
                                "SELECT leaseGeneration FROM app WHERE id=? AND generationToken=?",
                                Long.class,
                                id,
                                job.token));
        scheduleHeartbeat(id, job);
    }

    private void scheduleHeartbeat(long id, Job job) {
        long interval = Math.max(1, Math.min(30, leaseSeconds / 3));
        job.heartbeat =
                leaseScheduler.scheduleAtFixedRate(
                        () -> renewLease(id, job), interval, interval, TimeUnit.SECONDS);
    }

    private void renewLease(long id, Job job) {
        try {
            LocalDateTime now = dbNow();
            int changed =
                    jdbcTemplate.update(
                            "UPDATE app SET leaseUntil=?,updateTime=? WHERE id=?"
                                    + " AND generationStatus='GENERATING' AND generationToken=?"
                                    + " AND leaseGeneration=? AND leaseUntil>? AND cancelRequested=0",
                            now.plusSeconds(Math.max(1, leaseSeconds)),
                            now,
                            id,
                            job.token,
                            job.leaseGeneration,
                            now);
            if (changed != 1) cancelLostLease(id, job);
        } catch (RuntimeException error) {
            log.warn("生成任务续租失败 appId={} taskId={}", id, job.token, error);
        }
    }

    private void cancelLostLease(long id, Job job) {
        if (job.stopped.get()) return;
        job.stopped.set(true);
        if (job.project != null) job.project.cancel();
        job.stop.tryEmitValue("stop");
        LocalDateTime now = dbNow();
        jdbcTemplate.update(
                "UPDATE app SET generationStatus='STOPPED',generationError='生成已停止',"
                        + "generationToken='',generationOwner='',leaseUntil=NULL,cancelRequested=0,"
                        + "updateTime=? WHERE id=? AND generationToken=? AND leaseGeneration=?"
                        + " AND generationStatus='GENERATING'",
                now,
                id,
                job.token,
                job.leaseGeneration);
    }

    private static void stopHeartbeat(Job job) {
        if (job.heartbeat != null) job.heartbeat.cancel(false);
    }

    public Flux<String> generate(App app, String message) {
        return generate(app, message, () -> {});
    }

    /** 在成功认领生成任务后记录用户消息，拒绝并发请求时不写入历史。 */
    public Flux<String> generate(App app, String message, Runnable onStarted) {
        return generate(app, message, onStarted, () -> 0L);
    }

    public Flux<String> generate(
            App app, String message, Runnable onStarted, LongSupplier userMessageId) {
        return generate(app, message, onStarted, userMessageId, event -> {});
    }

    public Flux<String> generate(
            App app,
            String message,
            Runnable onStarted,
            LongSupplier userMessageId,
            Consumer<GenerationProgress> progress) {
        return generate(app, message, onStarted, userMessageId, progress, event -> {});
    }

    public Flux<String> generate(
            App app,
            String message,
            Runnable onStarted,
            LongSupplier userMessageId,
            Consumer<GenerationProgress> progress,
            Consumer<FileChangeEvent> onFileChange) {
        return generate(
                app, message, onStarted, userMessageId, progress, onFileChange, null);
    }

    public Flux<String> generate(
            App app,
            String message,
            Runnable onStarted,
            LongSupplier userMessageId,
            Consumer<GenerationProgress> progress,
            Consumer<FileChangeEvent> onFileChange,
            AiCredential credential) {
        return Flux.defer(
                        () -> {
                            // 与真正的模型调用处在同一条 boundedElastic 链路上，避免在 AppServiceImpl
                            // 设置后被 generation.generate(...).subscribeOn(...) 切线程丢失。
                            MonitorContextHolder.setContext(
                                    MonitorContext.builder()
                                            .userId(String.valueOf(app.getUserId()))
                                            .appId(String.valueOf(app.getId()))
                                            .build());
                            try {
                                return begin(
                                                app,
                                                message,
                                                onStarted,
                                                userMessageId,
                                                progress,
                                                onFileChange,
                                                credential)
                                        .doFinally(
                                                signal -> MonitorContextHolder.clearContext());
                            } catch (RuntimeException error) {
                                MonitorContextHolder.clearContext();
                                throw error;
                            }
                        })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Flux<String> begin(
            App app,
            String message,
            Runnable onStarted,
            LongSupplier userMessageId,
            Consumer<GenerationProgress> progress,
            Consumer<FileChangeEvent> onFileChange,
            AiCredential credential) {
        long id = app.getId();
        int baseline = workspace.ensureBaseline(id);
        GenerationMode mode = baseline > 0 ? GenerationMode.EDIT : GenerationMode.CREATE;
        Job job = new Job();
        job.mode = mode;
        job.credential = credential;
        job.userId = app.getUserId();
        ThrowUtils.throwIf(
                jobs.putIfAbsent(id, job) != null, ErrorCode.OPERATION_ERROR, "该应用正在生成，请先停止");
        final String request;
        try {
            claim(id, baseline, job);
            // 先认领任务再读取上下文，阻止回退/发布与上下文读取之间发生竞争。
            request = context(workspace.requireApp(id), message);
            log.info(
                    "开始应用生成 appId={}, codeGenType={}, mode={}",
                    id,
                    app.getCodeGenType(),
                    mode);
            onStarted.run();
            if (!isUserCredential(credential)
                    && isCacheableCreate(mode, message, app)
                    && aiResponseCache != null) {
                Map<String, String> cached =
                        aiResponseCache.findGeneration(app.getCodeGenType(), message);
                if (cached != null && !cached.isEmpty()) {
                    workspace.complete(id, job.token, cached, message);
                    jobs.remove(id, job);
                    log.info("复用 AI 生成结果 appId={}, codeGenType={}", id, app.getCodeGenType());
                    return Flux.just("已复用相同需求的历史生成结果，可查看右侧预览。");
                }
            }
            if ("vue_project".equals(app.getCodeGenType()))
                job.project =
                        new ProjectTask(
                                workspace.previewFiles(workspace.requireApp(id)),
                                progress,
                                onFileChange,
                                mode);
            if (job.project != null) job.project.taskId(job.token);
        } catch (RuntimeException error) {
            stopHeartbeat(job);
            jobs.remove(id, job);
            GenerationFailure failure = fail(id, job, error);
            if (failure != null) throw new GenerationFailureException(error, failure);
            throw error;
        }
        return Flux.defer(
                        () -> {
                            if (credential != null && credential.usesProviderModel()) {
                                return job.project != null
                                        ? projectRunner.stream(
                                                id,
                                                userMessageId.getAsLong(),
                                                request,
                                                job.project,
                                                mode,
                                                credential)
                                        : generator.generateCodeStream(
                                                request,
                                                message,
                                                CodeGenTypeEnum.getEnumByValue(
                                                        app.getCodeGenType()),
                                                id,
                                                userMessageId.getAsLong(),
                                                credential);
                            }
                            return job.project != null
                                    ? projectRunner.stream(
                                            id,
                                            userMessageId.getAsLong(),
                                            request,
                                            job.project,
                                            mode)
                                    : generator.generateCodeStream(
                                            request,
                                            message,
                                            CodeGenTypeEnum.getEnumByValue(app.getCodeGenType()),
                                            id,
                                            userMessageId.getAsLong());
                        })
                .timeout(Duration.ofSeconds(job.project == null ? 120 : 600))
                .retryWhen(
                        Retry.fixedDelay(1, Duration.ofSeconds(2))
                                .filter(AppGenerationService::isConnectFailure))
                .doOnNext(
                        chunk -> {
                            ThrowUtils.throwIf(
                                    job.code.length() + chunk.length() > 2_000_000,
                                    ErrorCode.OPERATION_ERROR,
                                    "模型输出过长，已停止");
                            job.code.append(chunk);
                        })
                .takeUntilOther(job.stop.asMono())
                .concatWith(Mono.defer(() -> finish(app, message, job)))
                .onErrorMap(
                        error -> {
                            GenerationFailure failure = fail(id, job, error);
                            return failure == null
                                    ? error
                                    : new GenerationFailureException(error, failure);
                        })
                .doOnCancel(() -> markStopped(id, job))
                .doFinally(
                        signal -> {
                            stopHeartbeat(job);
                            jobs.remove(id, job);
                            if (job.project != null) projectRunner.close(job.project);
                        });
    }

    /** 原始回复和版本均保存成功后，才更新记忆并检查自动摘要。 */
    public void afterConversationSaved(long appId, String userMessage, String aiResponse) {
        generator.rememberSuccessfulConversation(appId, userMessage, aiResponse);
    }

    public void afterConversationSaved(
            long appId, String userMessage, String aiResponse, AiCredential credential) {
        if (credential != null && credential.usesProviderModel()) {
            generator.rememberSuccessfulConversation(appId, userMessage, aiResponse, credential);
        } else {
            generator.rememberSuccessfulConversation(appId, userMessage, aiResponse);
        }
    }

    private Mono<String> finish(App app, String message, Job job) {
        if (job.stopped.get()) return Mono.error(new GenerationStoppedException());
        Map<String, String> files =
                job.project == null
                        ? parse(job.code.toString(), app.getCodeGenType())
                        : job.project.result();
        workspace.complete(
                app.getId(),
                job.token,
                job.leaseGeneration,
                job.baseVersion,
                files,
                message);
        stopHeartbeat(job);
        if (!isUserCredential(job.credential)
                && isCacheableCreate(job.mode, message, app)
                && aiResponseCache != null) {
            try {
                aiResponseCache.putGeneration(app.getCodeGenType(), message, files);
            } catch (RuntimeException error) {
                // 缓存失败不能影响已经完成的生成。
                log.warn("写入 AI 生成结果缓存失败 appId={}", app.getId(), error);
            }
        }
        return Mono.empty();
    }

    /** 只复用“从零创建且需求就是应用初始 prompt”的完整结果，避免错误复用修改上下文。 */
    private static boolean isCacheableCreate(GenerationMode mode, String message, App app) {
        return mode == GenerationMode.CREATE
                && message != null
                && Objects.equals(message, app.getInitPrompt());
    }

    private static boolean isUserCredential(AiCredential credential) {
        return credential != null && credential.isUser();
    }

    private static boolean isConnectFailure(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof HttpConnectTimeoutException
                    || current instanceof ConnectException) return true;
            current = current.getCause();
        }
        return false;
    }

    private GenerationFailure fail(long id, Job job, Throwable error) {
        boolean stopped = job.stopped.get();
        GenerationFailure failure = null;
        if (!stopped && job.claimed) {
            try {
                GenerationFailure resolved = GenerationFailureResolver.resolve(error, job.project);
                if (resolved != null) {
                    resolved = resolved.withTaskId(job.token);
                    String rawLog = rawLog(job, error, resolved);
                    if (generationErrors != null) {
                        resolved =
                                generationErrors.persist(
                                        job.token,
                                        id,
                                        job.userId == null ? 0L : job.userId,
                                        resolved,
                                        rawLog);
                    }
                    failure = resolved;
                }
            } catch (RuntimeException diagnosticError) {
                log.warn("解析或保存生成错误失败 appId={} taskId={}", id, job.token, diagnosticError);
            }
        }
        String state = stopped ? "STOPPED" : "FAILED";
        String reason;
        if (stopped) {
            reason = "生成已停止";
        } else if (failure != null) {
            reason = failure.message();
        } else if (job.project != null
                && !(error instanceof BusinessException)
                && (error instanceof GenerationStoppedException || isTimeout(error))) {
            // 外层超时取消上游时会同时 cancel ProjectTask，最终可能只留下
            // GenerationStoppedException；此时应提示工程生成超时，而不是通用保存失败。
            reason = "工程生成超时或连接中断，请稍后重试";
        } else {
            reason = safeError(error);
        }
        jdbcTemplate.update(
                "UPDATE app SET"
                    + " generationStatus=?,generationError=?,generationToken='',generationOwner='',"
                    + "leaseUntil=NULL,cancelRequested=0,updateTime=? WHERE"
                    + " id=? AND generationToken=? AND generationStatus='GENERATING'"
                    + " AND leaseGeneration=?",
                state,
                reason,
                LocalDateTime.now(),
                id,
                job.token,
                job.leaseGeneration);
        if (!stopped) {
            if (failure != null)
                log.warn(
                        "应用生成失败 appId={} taskId={} category={} code={}",
                        id,
                        job.token,
                        failure.category(),
                        failure.code());
            else log.warn("应用生成失败 appId={}", id, error);
        }
        return failure;
    }

    private String rawLog(Job job, Throwable error, GenerationFailure failure) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof BuildFailureException build) return build.rawLog();
        }
        if (job.project != null
                && ("BUILD".equals(failure.stage())
                        || "ENVIRONMENT".equals(failure.category()))) {
            return job.project.buildLog();
        }
        return null;
    }

    private String context(App app, String message) {
        if ("vue_project".equals(app.getCodeGenType()))
            return "应用最初目标：\n"
                    + Objects.toString(app.getInitPrompt(), "")
                    + "\n用户本轮要求：\n"
                    + message;
        Map<String, String> files = workspace.previewFiles(app);
        if (files.isEmpty()) return message;
        StringBuilder context =
                new StringBuilder("在当前版本的代码上按用户要求修改。仍然返回完整的 HTML、CSS 和 JavaScript 代码块。当前文件：\n");
        files.forEach(
                (name, code) ->
                        context.append("\n文件 ")
                                .append(name)
                                .append("\n")
                                .append(code)
                                .append("\n"));
        ThrowUtils.throwIf(context.length() > 120000, ErrorCode.OPERATION_ERROR, "当前代码过大，暂不支持继续生成");
        return context.append("\n用户本轮要求：\n").append(message).toString();
    }

    public boolean stop(long id, User user) {
        App app = workspace.requireApp(id);
        AppPolicy.owner(app, user);
        Job job = jobs.get(id);
        if (job != null) {
            markStopped(id, job);
            job.stop.tryEmitValue("stop");
        } else
            jdbcTemplate.update(
                    "UPDATE app SET cancelRequested=1,updateTime=?"
                            + " WHERE id=? AND generationStatus='GENERATING'",
                    dbNow(),
                    id);
        return true;
    }

    private void markStopped(long id, Job job) {
        job.stopped.set(true);
        if (job.project != null) job.project.cancel();
        stopHeartbeat(job);
        jdbcTemplate.update(
                "UPDATE app SET"
                    + " generationStatus='STOPPED',generationToken='',generationOwner='',"
                    + "leaseUntil=NULL,cancelRequested=0,generationError='生成已停止',updateTime=?"
                    + " WHERE id=? AND generationToken=? AND leaseGeneration=?"
                    + " AND generationStatus='GENERATING'",
                LocalDateTime.now(),
                id,
                job.token,
                job.leaseGeneration);
    }

    public static Map<String, String> parse(String text, String type) {
        CodeGenTypeEnum codeType = CodeGenTypeEnum.getEnumByValue(type);
        ThrowUtils.throwIf(codeType == null, ErrorCode.PARAMS_ERROR, "不支持的生成类型");
        Object parsed = CodeParserExecutor.executeParser(text, codeType);
        Map<String, String> files = new LinkedHashMap<>();
        if (parsed instanceof HtmlCodeResult html)
            files.put("index.html", Objects.toString(html.getHtmlCode(), ""));
        if (parsed instanceof MultiFileCodeResult multi) {
            files.put("index.html", Objects.toString(multi.getHtmlCode(), ""));
            files.put("style.css", Objects.toString(multi.getCssCode(), ""));
            files.put("script.js", Objects.toString(multi.getJsCode(), ""));
        }
        AppWorkspaceService.validateFiles(files);
        files.put("index.html", AppPageRenderer.prepareNativeAssets(files, true));
        AppWorkspaceService.validateFiles(files);
        return files;
    }

    public static String safeError(Throwable error) {
        if (error == null) return "模型生成或版本保存失败，请稍后重试";
        String guardrail = com.yuelei.appforge.ai.guardrail.GuardrailErrors.message(error);
        if (guardrail != null) return guardrail;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (!visited.add(current)) break;
            if (current instanceof BusinessException business
                    && business.getMessage() != null
                    && !business.getMessage().isBlank()) {
                return business.getMessage();
            }
            if (current instanceof GenerationStoppedException) {
                return "生成已停止";
            }
            if (isTimeout(current)) {
                return "连接模型服务超时，请检查后端网络后重试";
            }
        }
        return "模型生成或版本保存失败，请稍后重试";
    }

    private static boolean isTimeout(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (!visited.add(current)) break;
            if (current instanceof java.net.SocketTimeoutException
                    || current.getClass().getSimpleName().contains("Timeout")) {
                return true;
            }
        }
        return false;
    }

    public static class GenerationStoppedException extends RuntimeException {
        public GenerationStoppedException() {
            super("生成已停止");
        }
    }
}
