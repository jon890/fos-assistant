package com.bifos.assistant.memory.application.dto;

/**
 * 대화의 기억 지우기에서 일부만 지울 때 남길 값이다(docs/features/memory/memory-capture-rules/design.md 의 「바로 지우기와 되돌리기(PR1)」).
 *
 * @param title 남길 제목. 제목에도 지울 사실이 들었을 때만 준다. null 이면 지금 제목을 둔다
 * @param content 남길 본문
 * @param summary 남길 요약. null 이면 요약을 비운다. 지운 값이 요약에 남지 않게 한다
 */
public record MemoryRemainder(String title, String content, String summary) {
}
