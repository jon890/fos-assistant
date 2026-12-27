package com.bifos.assistant.mcp.tool.followup.application.dto;

/**
 * 할 일 제안의 인자를 거절한 까닭이다.
 *
 * @param code 틀린 칸과 까닭. 실행 기록의 오류 종류로 남으므로 받은 값을 넣지 않는다
 * @param message 모델이 읽는 까닭
 */
public record FollowUpProposeRefusal(String code, String message) {
}
