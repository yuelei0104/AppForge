package com.yuelei.appforge.model.dto.app;

import lombok.Data;

import java.io.Serializable;

@Data
public class AppDeployRequest implements Serializable {

    /**
     * 应用 id
     */
    private Long appId;

    /** 要发布的不可变版本；为空时使用当前版本。 */
    private String versionId;

    private static final long serialVersionUID = 1L;
}
