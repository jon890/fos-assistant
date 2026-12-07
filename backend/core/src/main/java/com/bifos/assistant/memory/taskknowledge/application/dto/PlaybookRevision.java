package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.time.Instant;

/**
 * 바뀌기 전의 원문과 그 원문을 교체한 관리자다. {@code deployed} 는 배포가 원문을 바꾼 줄이다. 수정자 번호가 비어 있어 이름 칸과 따로 낸다
 * (이름이 「배포」 인 사용자와 구분하려는 것이다).
 */
public record PlaybookRevision(int revision, String content, Instant changedAt, String changedBy, boolean deployed) {
}
