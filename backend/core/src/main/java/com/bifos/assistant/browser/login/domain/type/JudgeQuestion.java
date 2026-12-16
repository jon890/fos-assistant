package com.bifos.assistant.browser.login.domain.type;

/** 로그인 화면 판단에 묻는 물음의 종류다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」). */
public enum JudgeQuestion {
    /** 처음 본 화면이다. */
    FIRST,
    /** 값을 넣고 제출했거나 사람이 화면에서 무언가 한 뒤의 화면이다. 끝인지는 이 물음의 답만 정한다. */
    AFTER_SUBMIT
}
