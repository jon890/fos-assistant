package com.bifos.assistant.connector.handoff.application.dto;

import java.util.UUID;

/**
 * 연결 카드를 플러그인 준비를 기다리는 상태로 닫아 커밋했다. 닫는 사이에 준비가 끝났거나 이미 실패한 것을 바로 확인하게 한다.
 *
 * @param handoffId 닫은 카드의 공개 번호
 */
public record ConnectionAwaitingReady(UUID handoffId) {
}
