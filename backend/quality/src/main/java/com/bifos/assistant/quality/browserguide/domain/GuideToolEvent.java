package com.bifos.assistant.quality.browserguide.domain;

import java.time.Instant;

/**
 * 판정에 쓰는 도구 사건 하나다. 다른 패키지의 엔티티에 기대지 않으려고 필요한 칸만 옮긴다.
 *
 * @param started 시작 사건이면 참, 완료 사건이면 거짓
 * @param calledToolName 중계 도구로 부른 호출의 실제 이름. 완료 사건에만 적힌다
 */
public record GuideToolEvent(int sequence, boolean started, String toolName, String calledToolName, String toolCallId, Instant occurredAt) {
}
