package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;

/**
 * 비서에게 알리는 저장한 로그인의 상태다. 값과 아이디는 없다.
 *
 * @param attemptsLeft 이 일에서 비밀번호를 더 넣을 수 있는 횟수
 * @param neededHuman 지난번 로그인에 휴대폰 승인이나 인증번호가 필요했는가
 */
public record SavedLoginHint(SavedLoginStatus status, int attemptsLeft, boolean neededHuman) {
}
