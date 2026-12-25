package com.bifos.assistant.browser.login.domain.type;

/**
 * 비서가 쓰는 탭 하나를 로그인 화면인지 본 결과다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서의 로그인 알림」, 「PR9 비서 도구 거절」).
 * 값을 넣지 않고 카드를 낼지와 비서의 조작을 막을지만 정한다.
 */
public enum ScreenVerdict {
    /** 판단이 로그인 화면이라 했다. */
    LOGIN,
    /** 판단이 로그인 화면이 아니라 했다. */
    NOT_LOGIN,
    /** 판단이 사이트의 오류 페이지라 했다(없는 주소 등). 비서가 로그인을 요청한 화면에만 답한다. */
    PAGE_ERROR,
    /** 판단을 불렀지만 답을 받지 못했다(시간 초과, 한도 거절, 모양 오류). 기억하지 않아 다음 호출이 다시 판단한다. */
    FAILED,
    /** 그 루트 실행의 판단 상한에 닿아 부르지 않았다. */
    LIMIT,
    /** 최상위 화면이 {@code https} 가 아니라 판단하지 않았다. 알림 도구만 이 값을 받는다. */
    NOT_HTTPS,
    /** 최상위 화면이 공개 웹 주소가 아니라 판단에 보이지 않았다. 부르는 도구가 그 까닭을 알린다. */
    BLOCKED,
    /** 그 탭의 화면 요약을 읽지 못했다(탭이 없거나 꺼졌거나 화면 식이 실패). */
    UNREADABLE
}
