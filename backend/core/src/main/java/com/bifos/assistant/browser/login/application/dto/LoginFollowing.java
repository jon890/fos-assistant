package com.bifos.assistant.browser.login.application.dto;

import java.util.UUID;

/**
 * 다른 로그인 카드를 따라가는 넘기기 하나다(docs/features/browser/in-chat-login/design.md 의 「같은 로그인을 기다리는 다른 하위 작업」).
 *
 * @param leader 로그인을 받는 앞 카드의 공개 번호
 * @param site 로그인하는 사이트의 등록 도메인. 모르면 빈 글이다
 */
public record LoginFollowing(UUID leader, String site) {
}
