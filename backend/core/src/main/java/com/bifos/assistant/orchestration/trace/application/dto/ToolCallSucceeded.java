package com.bifos.assistant.orchestration.trace.application.dto;

import java.time.Instant;

/**
 * plugin 의 도구 기록 하나가 알린 MCP 도구의 성공이다. 연결 화면의 마지막 사용 시각을 적는 데 쓴다.
 *
 * <p>{@link PluginCallEnded} 와 달리 호출 번호가 없는 기록(코드 실행 안의 호출)에도 낸다. 이 사건을 내는 쪽은 어느 연결의 도구인지 모른다.
 *
 * @param profileName 토큰이 증명한 profile
 * @param toolName 도구의 등록 이름
 * @param startedAfter 도구가 아무리 일러도 이 시각에는 시작하지 않았다. 시각을 모르면 null
 */
public record ToolCallSucceeded(String profileName, String toolName, Instant startedAfter) {
}
