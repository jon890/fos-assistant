package com.bifos.assistant.followup.application.dto;

import java.util.Set;

/**
 * 할 일에서 시작한 일 하나의 출발점이다.
 *
 * @param questionMessageId 시작 글의 사용자 메시지
 * @param rootExecutionIds 그 메시지로 시작한 루트 실행
 */
public record StartedWork(Long questionMessageId, Set<Long> rootExecutionIds) {

    public StartedWork {
        rootExecutionIds = Set.copyOf(rootExecutionIds);
    }
}
