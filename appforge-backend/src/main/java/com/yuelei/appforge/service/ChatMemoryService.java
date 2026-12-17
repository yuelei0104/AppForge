package com.yuelei.appforge.service;

import com.yuelei.appforge.ai.credential.AiCredential;
import com.yuelei.appforge.model.entity.User;
import com.yuelei.appforge.model.vo.ChatMemoryVO;

public interface ChatMemoryService {
    ChatMemoryVO getStatus(long appId, User user);

    ChatMemoryVO compress(long appId, User user);

    void afterConversationSaved(long appId);

    /** 自动摘要沿用触发它的生成任务凭据快照。 */
    void afterConversationSaved(long appId, AiCredential credential);

    void invalidate(long appId);

    String buildPrompt(long appId, long beforeMessageId, String request);
}
