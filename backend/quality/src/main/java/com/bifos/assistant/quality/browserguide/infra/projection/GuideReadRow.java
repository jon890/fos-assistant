package com.bifos.assistant.quality.browserguide.infra.projection;

import java.time.Instant;

/**
 * 실행이 공통 요령 본문을 읽은 줄 하나다.
 *
 * @param toolCallId 읽기 호출 번호
 * @param createdAt 읽기를 남긴 시각
 */
public record GuideReadRow(Long executionId, String toolCallId, Instant createdAt) {
}
