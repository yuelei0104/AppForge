package com.yuelei.appforge.workspace.vue;

import com.yuelei.appforge.ai.AiCodeGeneratorServiceFactory;
import com.yuelei.appforge.ai.credential.AiCredential;
import com.yuelei.appforge.core.AiCodeGeneratorFacade;
import com.yuelei.appforge.model.enums.CodeGenTypeEnum;
import com.yuelei.appforge.workspace.GenerationMode;

import dev.langchain4j.data.message.TextContent;

import jakarta.annotation.Resource;

import org.springframework.stereotype.Service;

import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

@Service
public class VueProjectRunner {
    @Resource private AiCodeGeneratorServiceFactory factory;
    @Resource private AiCodeGeneratorFacade facade;

    @Resource private VueProjectBuilder builder;
    @Resource private com.yuelei.appforge.ai.tools.ToolManager toolManager;
    @Resource private VueSelfHealer selfHealer;

    public Flux<String> stream(
            long appId,
            long currentMessageId,
            String request,
            ProjectTask task) {
        return stream(appId, currentMessageId, request, task, GenerationMode.EDIT);
    }

    public Flux<String> stream(
            long appId,
            long currentMessageId,
            String request,
            ProjectTask task,
            GenerationMode mode) {
        return stream(appId, currentMessageId, request, task, mode, null);
    }

    public Flux<String> stream(
            long appId,
            long currentMessageId,
            String request,
            ProjectTask task,
            GenerationMode mode,
            AiCredential credential) {
        return Flux.defer(
                () -> {
                    String prompt = facade.contextForProject(request, appId, currentMessageId);
                    var manager =
                            toolManager == null
                                    ? com.yuelei.appforge.ai.tools.ToolManager.defaults()
                                    : toolManager;
                    var service =
                            factory.vueProjectService(
                                    manager.getTools(task, mode),
                                    new BudgetedStreamingModel(
                                            factory.getStreamingChatModel(
                                                    CodeGenTypeEnum.VUE_PROJECT, credential),
                                            task));
                    var stream =
                            mode == GenerationMode.CREATE
                                    ? service.create(TextContent.from(prompt))
                                    : service.edit(TextContent.from(prompt));
                    return com.yuelei.appforge.core.adapter.TokenStreamFluxAdapter.adapt(
                                    stream, task)
                            .concatWith(
                                    Flux.defer(
                                            () -> {
                                                task.check();
                                                return reactor.core.publisher.Mono.fromCallable(
                                                                () -> {
                                                                    task.check();
                                                                    int healedRounds = 0;
                                                                    try {
                                                                        task.complete(
                                                                                builder.build(task));
                                                                    } catch (RuntimeException error) {
                                                                        task.check();
                                                                        if (selfHealer == null) throw error;
                                                                        VueSelfHealer.SelfHealResult repaired =
                                                                                selfHealer.heal(
                                                                                        appId,
                                                                                        task,
                                                                                        request,
                                                                                        error,
                                                                                        credential);
                                                                        if (repaired == null) throw error;
                                                                        task.completeRepair(
                                                                                repaired.sources(),
                                                                                repaired.runtime());
                                                                        healedRounds = repaired.rounds();
                                                                        task.event(
                                                                                "build",
                                                                                "build",
                                                                                "",
                                                                                "SUCCEEDED",
                                                                                "构建网站已完成（自动修复）");
                                                                    }
                                                                    return cn.hutool.json.JSONUtil
                                                                            .toJsonStr(
                                                                                    new com.yuelei
                                                                                            .appforge
                                                                                            .ai
                                                                                            .model
                                                                                            .message
                                                                                            .AiResponseMessage(
                                                                                            "\n"
                                                                                                + (healedRounds > 0
                                                                                                        ? "网站已生成完成（已自动修复 "
                                                                                                                + healedRounds
                                                                                                                + " 轮）。"
                                                                                                        : "网站已生成完成。")));
                                                                })
                                                        .subscribeOn(Schedulers.boundedElastic());
                                            }))
                            .doOnCancel(task::cancel);
                });
    }

    public void close(ProjectTask task) {
        task.cancel();
        builder.removeContainer(task);
        task.close();
    }
}
