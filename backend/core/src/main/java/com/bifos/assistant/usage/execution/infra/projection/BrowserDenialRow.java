package com.bifos.assistant.usage.execution.infra.projection;

/**
 * 실패한 화면 도구의 완료 줄을 오류 요약과 도구 이름으로 센 조회 결과 한 줄이다.
 *
 * @param summary 저장한 오류 요약. 거절한 까닭의 코드가 아닐 수 있다
 * @param toolName 실행 기록의 도구 등록 이름. 중계 호출은 실제로 부른 도구의 이름
 */
public record BrowserDenialRow(String summary, String toolName, long count) {
}
