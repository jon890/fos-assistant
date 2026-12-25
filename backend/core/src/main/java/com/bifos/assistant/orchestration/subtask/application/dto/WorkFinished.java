package com.bifos.assistant.orchestration.subtask.application.dto;

/**
 * 일의 모든 하위 작업이 끝 상태가 되어 마무리했다는 사건이다. 마무리 시각을 적은 트랜잭션 안에서 내고, 듣는 쪽은 커밋 뒤에 결과 답을 연다
 * (docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
 */
public record WorkFinished(Long userId, Long conversationId, Long workId) {
}
