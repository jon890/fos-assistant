package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import java.time.Instant;

/** 화면과 관리자 목록에 보이는 브라우저 한 줄이다. 컨테이너 번호와 프로필 키는 싣지 않는다. */
public record UserBrowserSnapshot(
    Long id, Long userId, UserBrowserStatus status, String lastError, Instant startedAt, Instant lastActiveAt, Instant screenSince) {

    public static UserBrowserSnapshot of(UserBrowser browser) {
        return new UserBrowserSnapshot(
            browser.id(),
            browser.userId(),
            browser.status(),
            browser.lastError(),
            browser.startedAt(),
            browser.lastActiveAt(),
            browser.screenSince());
    }


    /** {@code since} 전부터 지금까지 켜져 있는가. 그 사이 다시 켜진 브라우저에는 그때의 탭이 없다. */
    public boolean runningSince(Instant since) {
        return status == UserBrowserStatus.RUNNING && startedAt != null && !startedAt.isAfter(since);
    }
}
