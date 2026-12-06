package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import java.util.List;

/**
 * 그만두기가 쓰는 맡긴 일 카드 하나다. {@code DelegatedTaskCards.task} 가 만든다.
 *
 * @param rows 카드에 든 판정 줄
 * @param delegations 멈출 맡긴 실행. 기준 실행이 맡긴 실행이면 그것이고, 「다 했어요」 로 이어 간 turn 이 바로 맡긴 실행이다
 * @param turns 도는 이어 간 turn 의 루트 실행. 그 turn 의 트리는 통째로 이 카드에 든다. 기준 실행이 turn 의 루트면 그 루트는 넣지 않는다
 * @param running 멈출 것이 아직 도는가. 이어 간 turn 이 돌거나, 멈출 맡긴 실행이나 그 아래(손자 포함) 가운데 도는 것이 있다
 */
public record TaskStopTarget(TaskCardView card, List<TaskActionRow> rows, List<Long> delegations, List<Long> turns,
    boolean running) {
}
