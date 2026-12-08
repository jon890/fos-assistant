package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginMethod;

/**
 * 다시 로그인에 쓸 수 있는 저장 줄 하나다. 값은 담지 않는다.
 *
 * @param loginHost 마지막으로 쓴 로그인 호스트의 기록. 넣기의 조건이 아니고, 값은 그 줄의 등록 도메인 아래 로그인 화면에 넣는다(설계 DECISION45)
 * @param recentAttempts 최근 1시간의 실제 시도 수
 * @param method 기억한 간편 로그인 방식. 있으면 다시 로그인이 같은 글의 단추를 누른다. 저장한 값으로 넣는 줄은 null 이다
 */
public record SavedLoginTarget(String loginHost, int recentAttempts, LoginMethod method) {
}
