package com.bifos.assistant.connector.action.application.dto;

import java.util.UUID;

/**
 * 연결 카드 요청의 결과다.
 *
 * @param status {@code BrowserLoginRequests} 의 결과 값
 * @param handoffId 적은 줄의 공개 번호. 줄을 적지 않았으면 null
 */
public record ConnectRequested(String status, UUID handoffId) {
}
