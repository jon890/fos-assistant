package com.bifos.assistant.browser.login.domain.type;

/**
 * 판단이 화면의 단추마다 고르는 쓰임이다(docs/features/browser/in-chat-login/design.md 의 「PR8 단계와 카드」 의 2026-12-05 줄). 카드는 쓰임의
 * 한국어 이름을 웹이 정해 보이고, 목록에 없는 단추만 화면 글을 보인다. 모델이 글을 지어 쓰지 않게 목록을 코드에 둔다(설계 DECISION35). 판단 답의 글은
 * 소문자 이름이다.
 */
public enum ButtonUse {
    /** 인증 요청을 다시 보낸다. */
    RESEND,
    /** 다른 방법으로 인증한다. */
    OTHER_METHOD,
    /** 인증번호로 로그인한다. */
    CODE_LOGIN,
    /** 인증을 그만둔다. */
    CANCEL,
    /** 로그인을 이어 간다(계정 고르기, 다음, 기존 계정으로 로그인, 로그인 유지 등). */
    CONTINUE,
    /** 결제한다. 금지 쓰임이다. */
    PAYMENT,
    /** 탈퇴하거나 계정을 지운다. 금지 쓰임이다. */
    WITHDRAW,
    /** 약관이나 권한에 동의한다. 금지 쓰임이다. */
    CONSENT,
    /** 비밀 값을 화면에 드러낸다. 금지 쓰임이다. */
    SECRET;


    /** 카드에 올리지 않고 서버가 누르지 않는 쓰임인가. 되돌릴 수 없는 쓰기와 비밀 값 드러내기다(flow.md 「로그인 고리」 의 서버에 남기는 규칙). */
    public boolean forbidden() {
        return this == PAYMENT || this == WITHDRAW || this == CONSENT || this == SECRET;
    }
}
