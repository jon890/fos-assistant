package com.bifos.assistant.connector.action.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인 카드 줄의 {@code login_dispatch} 값이다. 값마다 뜻과 들어오는 길은 docs/features/browser/login-card-reopen/design.md 의 "카드 줄의 상태" 가 갖는다.
 * 사이트 변경 선택 줄({@code site_change})이 같은 칸에 쓰는 값은 여기에 두지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginCardDispatch {

    /** 로그인 성공을 확인했다. */
    public static final String CONFIRMED = "CONFIRMED";
    /** 카드가 열린 동안 사이트가 로그인을 막았다. 만료 뒤에도 남는다. */
    public static final String BLOCKED = "BLOCKED";
    /** 시간이 지나 닫혔고 다시 열 수 있다. */
    public static final String REOPENABLE = "REOPENABLE";
    /** 사용자가 다시 열기를 눌렀고 대화가 비기를 기다린다. 비서가 띄운 카드만 쓴다. */
    public static final String REOPENING = "REOPENING";
    /** 다시 열어 일을 이어 갔다. */
    public static final String REOPENED = "REOPENED";
}
