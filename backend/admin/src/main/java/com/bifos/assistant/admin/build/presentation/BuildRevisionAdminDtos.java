package com.bifos.assistant.admin.build.presentation;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 현재 응답 백엔드의 빌드 기록을 담는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BuildRevisionAdminDtos {

    /** 빌드 기록을 알 수 없어도 빈 응답이 아니라 null 을 보인다. */
    public record BuildRevisionView(@JsonInclude(JsonInclude.Include.ALWAYS) @Nullable String sourceCommit) {
    }
}
