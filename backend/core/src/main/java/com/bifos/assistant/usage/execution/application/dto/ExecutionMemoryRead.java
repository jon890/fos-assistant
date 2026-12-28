package com.bifos.assistant.usage.execution.application.dto;

import java.time.Instant;

/**
 * 한 실행이 {@code memory_read} 로 본문을 한 번 읽은 기록이다.
 *
 * @param readAt 본문을 낸 시각
 * @param followed 그 읽기가 끝난 뒤 같은 실행이 다른 도구를 불렀는가. 참이면 모델이 그 결과를 받았다
 */
public record ExecutionMemoryRead(Long executionId, Long memoryId, Instant readAt, boolean followed) {
}
