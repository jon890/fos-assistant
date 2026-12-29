package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;

/**
 * 비서에게 알리는 저장한 로그인의 상태다. 값과 아이디는 없다.
 *
 * @param status 저장한 값의 상태. 저장한 값이 없으면 null
 * @param attemptsLeft 이 일에서 비밀번호를 더 넣을 수 있는 횟수
 * @param neededHuman 지난번에 저장한 비밀번호를 넣은 뒤에도 휴대폰 승인이나 인증번호처럼 사람이 할 단계가 나왔는가
 * @param method 지난번에 쓴 간편 로그인 단추의 글. 없으면 null
 */
public record SavedLoginHint(SavedLoginStatus status, int attemptsLeft, boolean neededHuman, String method) {

    /** 지금 이 일이 남긴 표시라 앞선 로그인의 사실이 아니다. */
    public SavedLoginHint withoutNeededHuman() {
        return new SavedLoginHint(status, attemptsLeft, false, method);
    }
}
