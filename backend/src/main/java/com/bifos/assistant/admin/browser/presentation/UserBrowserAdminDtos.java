package com.bifos.assistant.admin.browser.presentation;

import com.bifos.assistant.browser.application.dto.UserBrowserSnapshot;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 브라우저 경로가 주고받는 모양이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserBrowserAdminDtos {

    /** 관리자 목록의 한 줄이다. 컨테이너 번호와 프로필 키는 싣지 않는다. */
    public record AdminBrowserView(
        Long id,
        Long userId,
        String userName,
        String status,
        String lastError,
        Instant startedAt,
        Instant lastActiveAt) {

        static AdminBrowserView of(UserBrowserSnapshot browser, String userName) {
            return new AdminBrowserView(
                browser.id(),
                browser.userId(),
                userName,
                browser.status().name(),
                browser.lastError(),
                browser.startedAt(),
                browser.lastActiveAt());
        }
    }

    /** 그룹 전체의 에이전트 브라우저 조작 스위치다. 거짓이면 켜 둔 사용자도 쓰지 않는다. */
    public record AdminAgentControlView(boolean enabled) {
    }

    /**
     * 이전 웹 화면과 호환하기 위해 defaults 는 빈 목록으로 돌려준다. sites 는 그룹이 막는 사이트다(docs/features/browser/agent-browser/design.md 의 「PR4 관리자가 더하는 막는 사이트」). 저장한 목록을
     * 읽지 못해 모든 사이트를 막는 중이면 {@code readable} 이 거짓이고 {@code sites} 는 비어 있다. 다시 저장하면 풀린다.
     */
    public record AdminBlockedSitesView(List<String> defaults, List<String> sites, boolean readable) {
    }

    /** 그룹이 더한 막는 사이트를 통째로 바꾸는 본문이다. */
    public record AdminBlockedSitesRequest(List<String> sites) {

        /** 칸이 없거나 빈 항목이 있으면 {@code VALIDATION_FAILED} 다. */
        static List<String> required(AdminBlockedSitesRequest body) {
            if (body == null || body.sites() == null || body.sites().stream().anyMatch(Objects::isNull)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "sites is required");
            }
            return body.sites();
        }
    }

    /** 그룹 전체 스위치를 바꾸는 본문이다. */
    public record AdminAgentControlRequest(Boolean enabled) {

        /** 칸이 없으면 {@code VALIDATION_FAILED} 다. */
        static boolean required(AdminAgentControlRequest body) {
            if (body == null || body.enabled() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "enabled is required");
            }
            return body.enabled();
        }
    }
}
