package com.bifos.assistant.orchestration.subtask.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;

/**
 * 하위 작업 줄 하나의 상태와 결과 글이다.
 *
 * @param text 결과 실행의 답과 그 뒤에 끝난 그 하위 작업 안의 위임 답이다. 다른 에이전트가 쓴 글이다. 결과 실행이 없으면 null 이다
 */
public record SubtaskResult(Long subtaskId, SubtaskStatus status, String text) {
}
