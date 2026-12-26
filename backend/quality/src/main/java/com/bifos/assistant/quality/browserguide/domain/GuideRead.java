package com.bifos.assistant.quality.browserguide.domain;

import java.time.Instant;

/**
 * 공통 요령 본문을 읽은 실행 기록 줄 하나다.
 *
 * @param toolCallId 읽기 도구 호출의 번호. 없으면 null
 * @param recordedAt 줄을 남긴 시각. 읽기 호출의 사건을 찾지 못하면 이 시각으로 비교한다
 */
public record GuideRead(String toolCallId, Instant recordedAt) {
}
