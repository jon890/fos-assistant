package com.bifos.assistant.browser.login.domain.type;

/** 로그인 화면 판단에 묻는 물음의 종류다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」). */
public enum JudgeQuestion {
    /** 처음 본 화면이다. */
    FIRST,
    /** 값을 넣고 제출한 뒤의 화면이다. */
    AFTER_SUBMIT,
    /** 같은 호스트에 머무는 로그인이 끝났는지 다시 연 처음 주소 화면과 함께 묻는다(설계 「PR8 로그인 끝」). */
    END_CHECK
}
