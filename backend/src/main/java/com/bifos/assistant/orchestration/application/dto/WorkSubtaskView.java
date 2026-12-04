package com.bifos.assistant.orchestration.application.dto;

import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import java.time.Instant;
import java.util.List;

/**
 * 카드 조회가 읽는 하위 작업 줄 하나다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」). 일의 값({@code work*})은 같은 일의 줄마다 같다.
 *
 * @param name 줄 이름. 풀지 못하면 대신 보일 글이다
 * @param dependsOn 앞 하위 작업 번호
 * @param queuedAt 처음 줄 선 시각. 일의 첫 줄이면 일을 만든 시각이다
 */
public record WorkSubtaskView(
    Long subtaskId,
    Long workId,
    int seq,
    String name,
    Long agentId,
    SubtaskStatus status,
    List<Long> dependsOn,
    Long originExecutionId,
    Long questionMessageId,
    Long currentExecutionId,
    Instant queuedAt,
    Instant workStoppedAt,
    Instant workFinishedAt) {

    public WorkSubtaskView {
        dependsOn = List.copyOf(dependsOn);
    }
}
