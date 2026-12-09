package com.bifos.assistant.browser.login.application.dto;

/**
 * 바로 로그인과 간편 로그인이 계정 로그인 탭을 판단한 뒤 할 일이다(docs/features/browser/in-chat-login/design.md 의 「PR9 저장한 방식으로 바로 로그인」 의
 * 결과 표, 「PR9 동의와 계정 고르기」).
 */
public enum AccountTab {
    /** 서버가 계정 항목을 골랐다. 바뀐 화면을 다시 본다. */
    PRESSED,
    /** 계정 고르기 화면인데 고르지 않았다. 멈추고 카드가 묻는다. */
    ACCOUNT,
    /** 정보 제공 동의 화면이다. 멈추고 카드가 묻는다. */
    CONSENT,
    /** 그 밖의 화면이거나 판단이 없다. 지금 판정 그대로다. */
    OTHER
}
