package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 완료한 일과 작업 보드가 읽는 카드 하나다. 끝나지 않은 카드도 담아, 부르는 쪽이 그 카드에 묶인 쓰기와 승인을 아직 숨길 수 있게 한다.
 *
 * @param key 웹 {@code taskCardKey} 와 같은 {@code task:<번호>}, {@code work:<번호>}
 * @param finishedAt 끝 상태({@code SUCCEEDED}, {@code FAILED}, {@code STOPPED})일 때 끝난 시각. 카드 안의 실행하지 못한 승인을 확인한 시각까지 넣은
 * 가장 늦은 시각이다. 아니면 null
 * @param anchorExecutionId 사람이 있는 일인지 볼 실행. 맡긴 일 카드는 기준 실행, 일 카드는 하위 작업 실행이고 하위 작업 실행이 없으면 일을 맡긴
 * 실행. 둘 다 없으면 null
 * @param answerExecutionId 카드를 그리는 답의 실행. 질문 메시지 아래 카드면 null
 * @param anchorMessageId 카드를 그리는 질문 메시지. 답 아래 카드면 null
 * @param errorCode 실패 카드의 상태를 정한 실행의 오류 코드. 일 카드와 실패가 아닌 카드는 null
 * @param executionIds 카드에 묶인 실행 번호
 * @param actionIds 카드 안 승인 줄의 공개 번호
 * @param pendingRefusal 카드 안에 사람이 아직 확인하지 않은 실행하지 못한 승인이 남았다. 끝난 카드도 사람 차례라 완료한 일에 줄이 없다
 * @param view 대화의 카드 응답 그대로다. 작업 보드가 제목, 진행 한 줄, 하위 작업 줄, 질문을 읽는다
 * @param startedAt 묶음 실행 가운데 가장 먼저 시작한 시각. 실행이 없으면 null
 * @param changedAt 묶음 실행의 시작과 끝, 판정 줄의 넘기기와 결정과 실행 시각 가운데 가장 늦은 것. 상태를 가리지 않는다. 모두 없으면 null
 * (docs/features/agent/work-tree/design.md 의 「바뀐 시각」)
 * @param rows 카드에 묶인 판정 줄. 시각 순이다
 */
public record FinishedTaskCard(
    String key,
    Long taskId,
    Long workId,
    Long conversationId,
    TaskCardState state,
    AgentLabel agent,
    Instant finishedAt,
    Long anchorExecutionId,
    Long answerExecutionId,
    Long anchorMessageId,
    Long resultExecutionId,
    Long resultMessageId,
    String errorCode,
    Set<Long> executionIds,
    Set<UUID> actionIds,
    boolean pendingRefusal,
    TaskCardView view,
    Instant startedAt,
    Instant changedAt,
    List<TaskCardRow> rows) {

    public FinishedTaskCard {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }
}
