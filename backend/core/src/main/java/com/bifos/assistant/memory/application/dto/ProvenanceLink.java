package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryProvenance;
import java.time.Instant;
import java.util.UUID;

/**
 * 화면에 보이는 출처 표시 하나와 그 대화로 가는 길이다. 둘 다 null 이면 링크 없이 표시만 보인다.
 *
 * @param kind 표시의 종류
 * @param at 표시를 남긴 때
 * @param chatId 대화 화면으로 여는 대화의 공개 식별자
 * @param executionId 대화 화면이 없는 지난 대화면 그 실행 기록 화면으로 여는 실행 번호
 */
public record ProvenanceLink(MemoryProvenance.Kind kind, Instant at, UUID chatId, Long executionId) {
}
