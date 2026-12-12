package com.bifos.assistant.browser.simpleauth.application.dto;

/** 간편인증 도구가 여는 항목을 누른 결과다(chat-service-connection 설계 「PR8 간편인증 카드」 의 「여는 항목 누르기」, 설계 DECISION14). */
public enum SimpleAuthEntryOutcome {
    /** 눌렀고 새 글자 칸이 나왔다. 비서가 화면을 다시 읽고 카드를 청한다. */
    OPENED,
    /** 눌렀지만 새 글자 칸이 나오지 않았다. 다시 누르지 않고 원격 화면으로 넘긴다. */
    NO_FIELDS,
    /** 누른 뒤 OAuth 승인 주소나 다른 사이트로 가는 이동, 새 창을 막았다. 원격 화면으로 넘긴다. */
    LEFT,
    /** 이동을 끊는 장치를 켜지 못해 누르지 않았다. 원격 화면으로 넘긴다. */
    UNGUARDED,
    /** 이 탭에서 이미 한 번 눌렀다. 다시 누르지 않고 원격 화면으로 넘긴다. */
    ALREADY,
    /** 확인한 요소가 지금 화면에 없거나 바뀌었거나 누를 수 있는 요소가 아니다. 누르지 않았다. */
    INVALID,
    /** {@code https} 최상위 공개 웹 화면이 아니다. 누르지 않았다. */
    BLOCKED,
    /** 화면을 읽지 못했다. */
    UNREADABLE
}
