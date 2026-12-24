package com.bifos.assistant.orchestration.application.dto;

import com.bifos.assistant.orchestration.domain.SubtaskReport;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import java.time.Instant;
import java.util.List;

/**
 * 카드 조회가 읽는 하위 작업 줄 하나다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」). 일의 값({@code work*})은 같은 일의 줄마다 같다.
 *
 * @param name 줄 이름. 풀지 못하면 대신 보일 글이다
 * @param dependsOn 앞 하위 작업 번호
 * @param statusForDependents 뒤 줄이 앞 줄로 보는 이 줄의 상태({@code DelegatedSubtask#statusForDependents()})
 * @param queuedAt 마지막으로 줄 선 시각. 대화로 고치면 바뀐다
 * @param createdAt 줄을 만든 시각. 일의 첫 줄이면 일을 만든 시각이다
 * @param workTitle 비서가 붙인 일 이름. 없거나 풀지 못하면 null
 * @param report 맡은 에이전트의 마지막 보고. 없거나 읽지 못하거나, 이어서 도는 줄에 새 보고가 아직 없으면 null
 * @param movedAt 카드를 맨 아래로 옮길 기준 시각. 실행이 끝나 사람 손을 기다리며 멈춘 마지막 시각이고, 멈춘 적이 없으면 null
 */
public record WorkSubtaskView(
    Long subtaskId,
    Long workId,
    int seq,
    String name,
    Long agentId,
    SubtaskStatus status,
    List<Long> dependsOn,
    SubtaskStatus statusForDependents,
    Long originExecutionId,
    Long questionMessageId,
    Long currentExecutionId,
    Instant queuedAt,
    Instant workStoppedAt,
    Instant workFinishedAt,
    Long loginExpiredSubtaskId,
    String workFinishReason,
    Instant createdAt,
    String workTitle,
    SubtaskReport report,
    Instant startRequestedAt,
    Instant movedAt, boolean startFailurePending) {

    public WorkSubtaskView {
        dependsOn = List.copyOf(dependsOn);
    }
}
