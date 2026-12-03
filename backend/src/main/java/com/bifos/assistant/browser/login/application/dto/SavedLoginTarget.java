package com.bifos.assistant.browser.login.application.dto;

/**
 * 다시 로그인에 쓸 수 있는 저장 줄 하나다. 값은 담지 않는다.
 *
 * @param loginHost 저장할 때의 로그인 호스트. 저장한 값은 이 호스트에만 넣는다(설계 DECISION20)
 * @param recentAttempts 최근 1시간의 실제 시도 수
 */
public record SavedLoginTarget(String loginHost, int recentAttempts) {
}
