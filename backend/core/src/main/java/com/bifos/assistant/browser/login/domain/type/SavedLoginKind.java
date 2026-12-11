package com.bifos.assistant.browser.login.domain.type;

/**
 * 저장한 로그인 줄의 종류다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 본인 정보 저장」). 같은 사이트에 종류마다 한 줄이 있을 수
 * 있다. 데이터베이스에 이름으로 남으므로 이름을 바꾸지 않는다.
 */
public enum SavedLoginKind {
    /** 아이디와 비밀번호, 또는 로그인 방식이다. */
    LOGIN,
    /** 간편인증에 넣는 본인 정보와 고른 인증 앱 이름이다. */
    SIMPLE_AUTH
}
