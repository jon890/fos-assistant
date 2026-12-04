package com.bifos.assistant.browser.login.application.port;

import com.bifos.assistant.worklog.application.dto.WorkLogContext;

/**
 * 저장한 로그인을 꺼낸 작업 기록 줄의 맥락을 만든다(ADR-20261203 / work-log). 대화와 에이전트는 {@code browser} 보다 위 패키지가 가지므로
 * {@code orchestration} 의 {@code RunWorkLogs} 가 구현한다.
 */
public interface LoginWorkLogContexts {

    /**
     * @param userId 꺼낸 사용자
     * @param executionId 다시 로그인을 부른 실행. 사람이 카드에서 한 꺼내기처럼 실행이 없으면 null 이다
     * @return 실행을 찾으면 그 실행의 에이전트와 대화를 채운 맥락, 아니면 사용자만 있는 맥락
     */
    WorkLogContext of(Long userId, Long executionId);
}
