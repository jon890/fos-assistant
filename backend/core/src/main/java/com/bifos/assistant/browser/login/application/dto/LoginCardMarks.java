package com.bifos.assistant.browser.login.application.dto;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인 카드의 {@code working} 과 {@code saved} 칸에 넣는 값이다(설계 「PR11 접힌 줄과 서버 단계」 의 카드 상태의 새 칸). {@link LoginCardState} 의 문자열 상수는
 * 계약의 단추 무게 enum 과 같아야 하므로 이 값들은 따로 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginCardMarks {

    /** 이 진행 기록이 받은 값을 확인 안 됨으로 저장했다는 {@code saved} 값이다. */
    public static final String UNVERIFIED = "unverified";
    /** 누른 종류({@code working})다. 웹이 접힌 줄의 글을 고른다. */
    public static final String CREDENTIALS = "credentials";
    public static final String CODE = "code";
    public static final String ANSWER = "answer";
    public static final String PROVIDER = "provider";
    public static final String CONSENT = "consent";
    public static final String ACCOUNT = "account";
    public static final String REQUEST = "request";
    /** 원격 화면의 「다 했어요」 를 처리하는 중이다. */
    public static final String FINISH = "finish";
}
