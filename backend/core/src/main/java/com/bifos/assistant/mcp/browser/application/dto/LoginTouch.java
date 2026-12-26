package com.bifos.assistant.mcp.browser.application.dto;

/** 비서가 화면에 하려는 조작이다. 로그인 화면에서 무엇까지 받을지 정한다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」). */
public enum LoginTouch {
    /** 글자 넣기, 고르기, 여러 단계, 사람에게 넘기기. 로그인 화면이면 거절한다. */
    CHANGE,
    /** 요소 하나를 누르기만 한다. 로그인 화면이면 판단이 고른 것만 받는다. */
    PRESS,
    /** 앱에 넣을 코드가 보이는 화면({@code PageRead.codeClickable})에서 누르기만 한다. 로그인 화면이면 판단이 고른 것만 받고, 아니면 본인 인증 넘기기로 보내지 않고 받는다. */
    CODE_PRESS
}
