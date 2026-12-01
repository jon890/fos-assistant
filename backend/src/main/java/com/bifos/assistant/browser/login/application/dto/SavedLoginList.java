package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import java.time.Instant;
import java.util.List;

/**
 * 「저장한 로그인」 목록이다(docs/features/in-chat-login/design.md 의 「PR2 목록 API」). 비밀번호는 없다.
 *
 * @param available 설정 값이 켜져 있고 KEK 를 쓸 수 있는가. 거짓이면 화면이 「지금은 저장한 로그인을 쓰지 않아요」 를 보인다
 * @param items 값이 있는 줄
 * @param deleted 값을 지운 줄. 스위치와 기록만 남는다
 */
public record SavedLoginList(boolean available, List<Item> items, List<Deleted> deleted) {

    /**
     * 값이 있는 줄 하나다.
     *
     * @param username 아이디. 풀지 못하면 빈 글이다
     * @param blocked 지금 로그인을 막는 사이트인가. 읽을 때 {@code login_host} 로 판정한다
     */
    public record Item(
        String site,
        String siteName,
        String username,
        Instant savedAt,
        Instant lastUsedAt,
        SavedLoginStatus status,
        boolean blocked,
        boolean enabled,
        List<SavedLoginHistory.Day> history) {
    }

    /** 지운 줄 하나다. */
    public record Deleted(String site, String siteName, boolean enabled, List<SavedLoginHistory.Day> history) {
    }
}
