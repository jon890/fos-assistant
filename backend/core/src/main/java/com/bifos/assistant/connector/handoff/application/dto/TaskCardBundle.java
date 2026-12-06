package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;

/**
 * 카드 하나와 그 카드가 가진 판정 줄, 묶인 실행이다. 대화의 카드 응답과 같은 계산에서 나온다.
 *
 * @param rows 맡긴 일 카드는 그 카드의 판정 줄, 일 카드는 그 일의 하위 작업 실행이 낸 판정 줄
 * @param members 맡긴 일 카드는 기준 실행과 그 아래, 이어 간 turn 과 그 아래. 일 카드는 그 일의 하위 작업 실행과 그 아래
 */
public record TaskCardBundle(TaskCardView view, List<TaskActionRow> rows, List<AgentExecution> members) {
}
