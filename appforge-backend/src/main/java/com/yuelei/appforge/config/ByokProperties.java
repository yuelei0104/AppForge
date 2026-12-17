package com.yuelei.appforge.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** BYOK 基础配置；用户自己的 Key 使用单独的主密钥加密。 */
@Data
@Component
@ConfigurationProperties(prefix = "appforge.byok")
public class ByokProperties {
    /** 关闭后忽略用户保存的 Key，只按管理员开关使用平台 Key。 */
    private boolean enabled = true;

    /** Base64 编码的 32 字节 AES 主密钥；生产环境通过环境变量注入。 */
    private String masterKey;
}
