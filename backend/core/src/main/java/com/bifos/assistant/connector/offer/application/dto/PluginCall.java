package com.bifos.assistant.connector.offer.application.dto;

import java.time.Instant;

/**
 * 한 대화에서 플러그인 도구를 판정한 줄 하나다. 허용과 거절이 모두 남는다.
 *
 * @param originExecutionId 그 호출을 낸 실행
 * @param hermesTool Hermes 등록 이름({@code mcp__<서버>__<도구>})
 * @param createdAt 판정한 시각
 */
public record PluginCall(Long originExecutionId, String hermesTool, Instant createdAt) {
}
