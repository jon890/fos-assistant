package com.bifos.assistant.connector.action.application.dto;

import java.util.List;

/**
 * 실행이 만난 로그인 화면의 로그인이 끝났다.
 *
 * @param originExecutionId 로그인 화면을 만난 실행
 * @param waitingSubtaskIds 그 로그인 카드를 함께 기다리던 하위 작업. 카드 없이 끝난 로그인이면 비어 있다
 * @param site 로그인한 등록 도메인. 간편 로그인이면 제공자가 아니라 원래 사이트다
 */
public record SiteLoggedIn(Long userId, Long originExecutionId, List<Long> waitingSubtaskIds, String site) {
    public SiteLoggedIn {
        waitingSubtaskIds = List.copyOf(waitingSubtaskIds);
    }
}
