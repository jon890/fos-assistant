package com.bifos.assistant.browser.login.domain.type;

/** 로그인 화면 판단에 묻는 물음의 종류다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」). */
public enum JudgeQuestion {
    /** 처음 본 화면이다. */
    FIRST,
    /** 값을 넣고 제출했거나 사람이 화면에서 무언가 한 뒤의 화면이다. 끝인지는 이 물음의 답만 정한다. */
    AFTER_SUBMIT,
    /**
     * 간편 로그인의 계정 단계를 마치고 원래 사이트로 돌아온 화면이다. 원래 사이트에 로그인됐는지와 남은 단계는 이 물음의 답만 정한다
     * (docs/features/browser/in-chat-login/flow.md 의 「간편 로그인」).
     */
    PROVIDER_RETURN
}
