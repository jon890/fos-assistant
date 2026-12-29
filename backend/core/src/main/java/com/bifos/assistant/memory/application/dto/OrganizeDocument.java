package com.bifos.assistant.memory.application.dto;

import java.time.Instant;

/**
 * 하루 정리가 본문을 읽을 수 있는 쓰는 중 개인 문서 하나다({@code docs/features/memory/memory-capture-rules/design.md} 의 「끝내지 못한 정리 이어 가기」).
 *
 * @param memoryId 그 문서 번호
 * @param collection 그 문서의 영역
 * @param title 그 문서 제목
 * @param summary 그 문서의 한 줄 요약. 없으면 빈 글이다
 * @param updatedAt 마지막으로 바뀐 시각. 이보다 먼저 읽은 기록은 지금 글을 읽은 것이 아니다
 */
public record OrganizeDocument(Long memoryId, String collection, String title, String summary, Instant updatedAt) {
}
