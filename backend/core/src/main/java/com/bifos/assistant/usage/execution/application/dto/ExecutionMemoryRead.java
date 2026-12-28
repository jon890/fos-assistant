package com.bifos.assistant.usage.execution.application.dto;

import java.time.Instant;

/**
 * 한 실행이 {@code memory_read} 로 본문을 한 번 읽은 기록이다.
 *
 * @param toolCallId 그 호출의 Hermes 도구 호출 id. 모르면 null 이다
 * @param readAt 본문을 낸 시각
 */
public record ExecutionMemoryRead(Long executionId, Long memoryId, String toolCallId, Instant readAt) {
}
