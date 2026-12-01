package com.bifos.assistant.chat.conversation.application.dto;

import com.bifos.assistant.memory.domain.type.MemoryScope;
import java.util.List;

/**
 * 대화의 답 하나가 {@code memory_read} 로 본문을 읽은 기억 하나다(ADR-20261008 / memory-facts). 제목과 범위는 지금 값이고 본문은
 * 내지 않는다.
 *
 * <p>{@code toolCallIds} 는 그 기억을 읽은 {@code memory_read} 호출의 Hermes 도구 호출 id 다. 화면이 작업 과정의 그 도구 줄에 제목을
 * 붙이는 데 쓴다. id 를 남기기 전의 기록이면 비어 있다.
 */
public record MemoryUse(Long executionId, Long memoryId, String title, MemoryScope scope, List<String> toolCallIds) {
}
