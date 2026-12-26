package com.bifos.assistant.browser.login.domain.type;

/**
 * 저장한 로그인 줄의 종류다. 로그인 줄은 사이트마다, 간편인증 줄과 계좌 줄은 사람마다 하나다. 데이터베이스에 이름으로 남으므로 이름을 바꾸지 않는다.
 */
public enum SavedLoginKind {
    /** 아이디와 비밀번호, 또는 로그인 방식이다. */
    LOGIN,
    /** 여러 사이트의 본인 확인에 쓰는 본인 정보 한 벌이다. */
    SIMPLE_AUTH,
    /** 저장한 계좌 전부다. {@code history} 가 로그인 기록이 아니라 계좌 요약의 모양이다(docs/features/memory/account-numbers/design.md 의 「저장」). */
    BANK_ACCOUNT
}
