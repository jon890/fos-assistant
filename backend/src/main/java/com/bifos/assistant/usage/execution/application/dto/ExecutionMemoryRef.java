package com.bifos.assistant.usage.execution.application.dto;

import java.util.List;

/**
 * 한 실행이 {@code memory_read} 로 본문을 읽은 Memory 항목 하나의 참조다(ADR-20261008 / memory-facts).
 *
 * @param executionId 실행 번호
 * @param agentId 그 실행의 에이전트 번호. 없는 실행이면 null 이다
 * @param memoryId Memory 번호
 * @param toolCallIds 그 항목을 읽은 {@code memory_read} 호출의 Hermes 도구 호출 id. 읽은 순서다. id 를 남기기 전의 기록이면 비어 있다
 */
public record ExecutionMemoryRef(Long executionId, Long agentId, Long memoryId, List<String> toolCallIds) {
}
