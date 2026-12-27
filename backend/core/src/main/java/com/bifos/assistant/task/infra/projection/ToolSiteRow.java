package com.bifos.assistant.task.infra.projection;

/**
 * 실행이 끝낸 「내 브라우저」 도구 하나와 그 줄의 {@code detail} 이다. 브라우저 도구의 끝 사건에는 서버가 본 사이트 이름(호스트)만 남는다
 * ({@code BrowserToolSites}). 적힌 것이 없으면 비어 있다.
 */
public record ToolSiteRow(Long executionId, String toolName, String detail) {
}
