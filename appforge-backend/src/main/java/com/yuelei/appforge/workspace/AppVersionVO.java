package com.yuelei.appforge.workspace;

import java.time.LocalDateTime;

public record AppVersionVO(
        String versionId,
        int version,
        String kind,
        Integer sourceVersion,
        String summary,
        LocalDateTime createTime) {}
