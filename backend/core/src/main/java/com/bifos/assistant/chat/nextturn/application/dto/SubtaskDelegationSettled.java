package com.bifos.assistant.chat.nextturn.application.dto;

/** 실행이 끝난 뒤 하위 작업의 상태를 저장했다. 대화의 맡긴 줄을 다시 읽는 사건이다. */
public record SubtaskDelegationSettled(Long conversationId, Long executionId) {
}
