package com.bifos.assistant.browser.login.application.dto;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인 카드의 {@code working}, {@code saved}, {@code hint}, {@code notice} 칸에 넣는 값이다(설계 「PR11 접힌 줄과 서버 단계」 의 카드 상태의 새 칸). {@link LoginCardState} 의 문자열 상수는
 * 계약의 단추 무게 enum 과 같아야 하므로 이 값들은 따로 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginCardMarks {

    /** 이 진행 기록이 받은 값을 확인 안 됨으로 저장했다는 {@code saved} 값이다. */
    public static final String UNVERIFIED = "unverified";
    /** 로그인은 끝났지만 저장할 아이디와 비밀번호를 다시 받는 카드의 {@code notice} 다. */
    public static final String REENTER = "reenter";
    /** 누른 종류({@code working})다. 웹이 접힌 줄의 글을 고른다. */
    public static final String CREDENTIALS = "credentials";
    public static final String CODE = "code";
    public static final String ANSWER = "answer";
    public static final String PROVIDER = "provider";
    public static final String CONSENT = "consent";
    public static final String ACCOUNT = "account";
    public static final String REQUEST = "request";
    /** 원격 화면의 「다 했어요」 를 아직 확인하는 중이라는 {@code hint} 값이다. */
    public static final String CHECKING = "checking";
    /** 늦게 끝난 「다 했어요」 의 확인이 로그인의 끝이 아니었거나 실패했다는 {@code hint} 값이다. */
    public static final String NOT_DONE = "not_done";
    /** 카드로 제출했는데 같은 칸으로 돌아왔고 사이트가 까닭을 보이지 않았다는 {@code hint} 값이다. */
    public static final String NOT_ACCEPTED = "not_accepted";
    /** "다시 해 보기" 로 로그인 화면을 다시 열었는데 사이트가 응답하지 않아 값을 넣지 않았다는 {@code hint} 값이다. */
    public static final String NO_RESPONSE = "no_response";
    /** {@link #NO_RESPONSE} 와 같지만 앞서 사이트가 로그인을 막은 카드다. 웹이 다시 해 보기를 권하지 않는다. */
    public static final String NO_RESPONSE_BLOCKED = "no_response_blocked";
}
