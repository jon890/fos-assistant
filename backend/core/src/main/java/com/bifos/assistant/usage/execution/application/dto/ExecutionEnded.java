package com.bifos.assistant.usage.execution.application.dto;

/** 실행이 성공, 실패, 취소 가운데 하나로 끝나 저장됐다는 사건이다. 실행마다 메모리에 둔 것을 지우는 쪽이 듣는다. */
public record ExecutionEnded(Long executionId) {
}
