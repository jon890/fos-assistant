package com.bifos.assistant.connector.action.application.dto;

/**
 * 실행이 만난 로그인 화면의 로그인이 끝났다.
 *
 * @param originExecutionId 로그인 화면을 만난 실행
 * @param site 로그인한 등록 도메인. 간편 로그인이면 제공자가 아니라 원래 사이트다
 */
public record SiteLoggedIn(Long userId, Long originExecutionId, String site) {
}
