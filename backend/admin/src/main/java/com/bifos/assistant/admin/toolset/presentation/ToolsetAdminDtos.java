package com.bifos.assistant.admin.toolset.presentation;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 toolset 경로의 요청이다. 응답은 계약에서 만든 record 를 돌려준다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolsetAdminDtos {

    public record HiddenToolsetsRequest(@NotNull List<@NotBlank String> hidden) {
    }

    /** 에이전트 API 실행에 켤 toolset 전체다. */
    public record UpdateToolsetsRequest(@NotNull List<@NotBlank String> enabled) {
    }

    /** 도구 하나를 켜거나 끄는 요청이다. */
    public record ToggleToolsetRequest(@NotNull Boolean enabled) {
    }
}
