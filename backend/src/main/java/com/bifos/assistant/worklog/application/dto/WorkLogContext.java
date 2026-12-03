package com.bifos.assistant.worklog.application.dto;

import java.util.Objects;
import java.util.UUID;

/**
 * 작업 기록 줄의 실행 맥락이다. {@code worklog} 는 대화와 실행을 모르므로 부르는 쪽이 만들어 넘긴다.
 *
 * @param userId 그 동작을 실행한 실행의 사용자. 그룹 공개 에이전트면 요청한 사람이다
 * @param agentId 그 실행의 에이전트. 실행이 없으면 null
 * @param agentName 그때 에이전트 이름. 실행이 없으면 null
 * @param conversationPublicId 그 실행의 대화 공개 번호. 대화가 없으면 null
 * @param executionId 그 실행의 번호. 사람이 한 꺼내기처럼 실행이 없으면 null
 */
public record WorkLogContext(Long userId, Long agentId, String agentName, UUID conversationPublicId, Long executionId) {

    public WorkLogContext {
        Objects.requireNonNull(userId, "work log user");
    }
}
