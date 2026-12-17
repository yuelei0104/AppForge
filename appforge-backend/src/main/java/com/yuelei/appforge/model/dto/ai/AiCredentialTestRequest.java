package com.yuelei.appforge.model.dto.ai;

/** apiKey 为空时验证已保存的 Key，否则只验证输入内容且不保存。 */
public record AiCredentialTestRequest(String apiKey, String provider) {}
